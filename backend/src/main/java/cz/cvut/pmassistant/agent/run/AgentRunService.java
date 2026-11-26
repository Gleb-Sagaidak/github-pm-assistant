package cz.cvut.pmassistant.agent.run;

import java.time.Clock;
import java.time.Duration;
import java.util.Optional;
import java.util.UUID;
import java.util.concurrent.Executor;
import java.util.concurrent.RejectedExecutionException;

import org.springframework.beans.factory.annotation.Qualifier;
import org.springframework.context.annotation.Lazy;
import org.springframework.data.domain.PageRequest;
import org.springframework.stereotype.Service;

import cz.cvut.pmassistant.agent.AgentRunRecorder;
import cz.cvut.pmassistant.agent.AgentRunResult;
import cz.cvut.pmassistant.agent.FailureReason;
import cz.cvut.pmassistant.agent.RunContext;
import cz.cvut.pmassistant.agent.persistence.AgentRun;
import cz.cvut.pmassistant.agent.persistence.AgentRunRepository;
import cz.cvut.pmassistant.agent.quota.RunQuotaService;
import cz.cvut.pmassistant.agent.triage.IssueSnapshot;
import cz.cvut.pmassistant.agent.triage.TriageAgentFactory;
import cz.cvut.pmassistant.agent.triage.TriageTarget;
import cz.cvut.pmassistant.config.AppProperties;
import cz.cvut.pmassistant.github.CachingGitHubReader;
import cz.cvut.pmassistant.github.GitHubClients;
import cz.cvut.pmassistant.github.GitHubReader;
import cz.cvut.pmassistant.github.http.GitHubApiException;
import cz.cvut.pmassistant.github.model.Issue;
import cz.cvut.pmassistant.github.model.RepoRef;
import cz.cvut.pmassistant.llm.LlmClient;
import cz.cvut.pmassistant.llm.model.Usage;
import cz.cvut.pmassistant.tenant.CurrentUser;
import cz.cvut.pmassistant.tenant.RepositoryNotFoundException;
import cz.cvut.pmassistant.tenant.WorkspaceRef;
import cz.cvut.pmassistant.tenant.labels.LabelSnapshot;
import cz.cvut.pmassistant.tenant.labels.LabelSyncService;
import cz.cvut.pmassistant.tenant.labels.LabelsNotConfirmedException;
import cz.cvut.pmassistant.tenant.labels.RepositoryLabelService;
import cz.cvut.pmassistant.tenant.persistence.WorkspaceRepo;
import cz.cvut.pmassistant.tenant.persistence.WorkspaceRepoRepository;

import tools.jackson.databind.JsonNode;
import tools.jackson.databind.json.JsonMapper;
import tools.jackson.databind.node.ObjectNode;

/**
 * Starts triage runs (FR5). Everything a refusal depends on is checked in the request, so the caller gets a clear
 * answer at once; the run itself happens later on a worker, and the caller follows it by its id.
 * <p>
 * In order: the repository is the workspace's and its label roles are confirmed; an equal run is not already in
 * progress; the workspace is within its quota; the labels are loaded afresh and frozen; the issue is read and
 * frozen as a snapshot (what the proposal will be judged against later). Then the run is queued and handed to a
 * worker.
 */
@Service
public class AgentRunService {

	/** @param alreadyRunning true if the id is that of a run already in progress for this issue */
	public record Started(UUID runId, boolean alreadyRunning) {
	}

	private static final JsonMapper JSON = JsonMapper.builder().build();

	private final WorkspaceRepoRepository repos;
	private final RepositoryLabelService labels;
	private final LabelSyncService labelSync;
	private final RunQuotaService quota;
	private final AgentRunRepository runs;
	private final AgentRunRecorder recorder;
	private final TriageRunner runner;
	private final GitHubClients clients;
	private final LlmClient llm;
	private final Executor executor;
	private final Clock clock;
	private final Duration staleAfter;
	/** Makes "is it already running? no: queue it" one step. The service runs in one process, so a lock is enough. */
	private final Object queueLock = new Object();

	AgentRunService(WorkspaceRepoRepository repos, RepositoryLabelService labels, LabelSyncService labelSync,
			RunQuotaService quota, AgentRunRepository runs, AgentRunRecorder recorder, TriageRunner runner,
			@Lazy GitHubClients clients, LlmClient llm, @Qualifier("agentRunExecutor") Executor executor,
			Clock clock, AppProperties properties) {
		this.repos = repos;
		this.labels = labels;
		this.labelSync = labelSync;
		this.quota = quota;
		this.runs = runs;
		this.recorder = recorder;
		this.runner = runner;
		this.clients = clients;
		this.llm = llm;
		this.executor = executor;
		this.clock = clock;
		this.staleAfter = properties.defaults().staleRunAfter();
	}

	/**
	 * @param githubRepoId the numeric GitHub id of a repository of the workspace
	 * @throws RepositoryNotFoundException if the repository is not in the workspace
	 * @throws LabelsNotConfirmedException if the team lead has not confirmed the label roles
	 * @throws RunRejectedException        if the quota, the limit of runs or the installation forbids a new run
	 * @throws IssueNotTriageableException if the issue does not exist or is a pull request
	 * @throws GitHubApiException          if GitHub could not be asked (labels or issue)
	 * @throws RunQueueFullException       if too many runs are waiting
	 */
	public Started startTriage(WorkspaceRef workspace, CurrentUser user, long githubRepoId, int issueNumber) {
		WorkspaceRepo repo = repos.findByWorkspaceId(workspace.workspaceId()).stream()
				.filter(candidate -> candidate.getGithubRepoId() == githubRepoId).findFirst()
				.orElseThrow(() -> new RepositoryNotFoundException(githubRepoId));
		RepoRef repoRef = repo.toRepoRef();
		if (repo.getLabelsConfirmedAt() == null) {
			throw new LabelsNotConfirmedException(repoRef.fullName());
		}
		Optional<AgentRun> running = inProgress(workspace, repoRef, issueNumber);
		if (running.isPresent()) {
			return new Started(running.get().getId(), true);
		}
		RunQuotaService.Decision decision = quota.checkCanStart(workspace, user.login());
		if (!decision.allowed()) {
			throw new RunRejectedException(decision);
		}

		// Roles may have changed and labels may have been added since the last look: this run uses the labels as
		// they are now, and keeps them as they are until it ends.
		labelSync.syncRepository(workspace, repo.getId());
		LabelSnapshot snapshot = labels.snapshot(workspace, repo.getId());
		RunContext context = RunContext.forNewRun(workspace, clock);
		IssueSnapshot issue = readIssue(workspace, repoRef, issueNumber, context);
		TriageTarget target = new TriageTarget(repoRef, issueNumber);
		JsonNode input = input(repoRef, issueNumber, issue);

		synchronized (queueLock) {
			Optional<AgentRun> raced = inProgress(workspace, repoRef, issueNumber);
			if (raced.isPresent()) {
				return new Started(raced.get().getId(), true);
			}
			runs.save(AgentRun.queued(new AgentRunRecorder.RunStart(context.runId(), workspace.workspaceId(),
					githubRepoId, user.appUserId(), TriageAgentFactory.AGENT_NAME, "MANUAL", input, llm.model(),
					clock.instant()), issueNumber));
		}
		try {
			executor.execute(() -> runner.run(workspace, target, snapshot, context, user.appUserId(), input));
		}
		catch (RejectedExecutionException e) {
			recorder.finished(context.runId(), new AgentRunRecorder.RunFinish(workspace.workspaceId(), clock.instant(),
					new AgentRunResult.Failed(FailureReason.INTERNAL_ERROR, "The queue of runs was full"), 0,
					Usage.ZERO, 0));
			throw new RunQueueFullException();
		}
		return new Started(context.runId(), false);
	}

	private Optional<AgentRun> inProgress(WorkspaceRef workspace, RepoRef repo, int issueNumber) {
		return runs.findInProgressForIssue(workspace.workspaceId(), repo.githubRepoId(), issueNumber,
				TriageAgentFactory.AGENT_NAME, clock.instant().minus(staleAfter), PageRequest.of(0, 1)).stream()
				.findFirst();
	}

	/** Reads the issue through the run's own cache, so the first {@code get_issue} of the agent shows this very state. */
	private IssueSnapshot readIssue(WorkspaceRef workspace, RepoRef repo, int issueNumber, RunContext context) {
		GitHubReader reader = new CachingGitHubReader(clients.readerFor(workspace.installationId()), context.cache());
		Issue issue;
		try {
			issue = reader.getIssue(repo, issueNumber);
		}
		catch (GitHubApiException.NotFound e) {
			throw new IssueNotTriageableException(IssueNotTriageableException.Reason.NOT_FOUND,
					"There is no issue #" + issueNumber + " in " + repo.fullName());
		}
		if (issue.isPullRequest()) {
			throw new IssueNotTriageableException(IssueNotTriageableException.Reason.PULL_REQUEST,
					"#" + issueNumber + " is a pull request, not an issue");
		}
		return IssueSnapshot.from(issue);
	}

	private static JsonNode input(RepoRef repo, int issueNumber, IssueSnapshot snapshot) {
		ObjectNode input = JSON.createObjectNode();
		input.put("repository", repo.fullName());
		input.put("issueNumber", issueNumber);
		input.set("snapshot", JSON.valueToTree(snapshot));
		return input;
	}
}
