package cz.cvut.pmassistant.proposal;

import java.time.Instant;
import java.util.List;
import java.util.Map;
import java.util.UUID;
import java.util.function.Function;
import java.util.stream.Collectors;

import org.springframework.context.annotation.Lazy;
import org.springframework.data.domain.PageRequest;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;

import cz.cvut.pmassistant.agent.triage.IssueSnapshot;
import cz.cvut.pmassistant.api.ApiException;
import cz.cvut.pmassistant.github.GitHubClients;
import cz.cvut.pmassistant.github.http.GitHubApiException;
import cz.cvut.pmassistant.github.model.RepoRef;
import cz.cvut.pmassistant.proposal.persistence.ActionResult;
import cz.cvut.pmassistant.proposal.persistence.ActionResultRepository;
import cz.cvut.pmassistant.proposal.persistence.Decision;
import cz.cvut.pmassistant.proposal.persistence.DecisionRepository;
import cz.cvut.pmassistant.proposal.persistence.Proposal;
import cz.cvut.pmassistant.proposal.persistence.ProposalRepository;
import cz.cvut.pmassistant.proposal.persistence.ProposedAction;
import cz.cvut.pmassistant.proposal.persistence.ProposedActionRepository;
import cz.cvut.pmassistant.tenant.WorkspaceRef;

import tools.jackson.databind.JsonNode;

/** Reading proposals back. A proposal is found only through the workspace it belongs to. */
@Service
public class ProposalQueries {

	/** How many proposals a page holds. */
	public static final int PAGE_SIZE = 20;

	/** A proposal in a list; the title is that of the issue when the agent looked at it. */
	public record Summary(UUID id, String status, long repoId, int issueNumber, String title, String agent,
			Instant createdAt, Instant decidedAt) {
	}

	/** A page of proposals, newest first; {@code hasMore} tells whether a next page exists. */
	public record Page(int page, boolean hasMore, List<Summary> proposals) {
	}

	/** What happened to an action when the proposal was executed. */
	public record ResultView(String status, String detail, String githubRequestId, Instant executedAt) {
	}

	/** One action, with its result once the proposal has been executed (null before). */
	public record ActionView(UUID id, int seq, String type, JsonNode params, String justification, ResultView result) {
	}

	public record DecisionView(String outcome, String decidedBy, Instant decidedAt, String comment) {
	}

	/**
	 * The issue as it is on GitHub now.
	 *
	 * @param changedSince true if it differs from what the agent saw: the proposal would be refused as stale
	 */
	public record CurrentIssue(IssueSnapshot issue, boolean changedSince) {
	}

	/**
	 * A proposal with everything a person needs to decide on it.
	 *
	 * @param runId        the run that made it; its steps are shown by the runs API
	 * @param snapshot     the issue as the agent saw it
	 * @param justification the whole answer of the agent, with the reasons
	 * @param decision     null until somebody has decided
	 * @param currentIssue null if GitHub could not be asked or the repository is no longer in the workspace
	 */
	public record Detail(UUID id, String status, long repoId, int issueNumber, UUID runId, String agent,
			Instant createdAt, Instant decidedAt, Instant appliedAt, JsonNode snapshot, JsonNode justification,
			List<ActionView> actions, DecisionView decision, CurrentIssue currentIssue) {
	}

	private final ProposalRepository proposals;
	private final ProposedActionRepository actions;
	private final DecisionRepository decisions;
	private final ActionResultRepository results;
	private final GitHubClients clients;

	ProposalQueries(ProposalRepository proposals, ProposedActionRepository actions, DecisionRepository decisions,
			ActionResultRepository results, @Lazy GitHubClients clients) {
		this.proposals = proposals;
		this.actions = actions;
		this.decisions = decisions;
		this.results = results;
		this.clients = clients;
	}

	/**
	 * @param status only proposals in this status, or null for all
	 * @param page   counting from zero
	 */
	@Transactional(readOnly = true)
	public Page list(WorkspaceRef workspace, ProposalStatus status, int page) {
		int number = Math.max(page, 0);
		List<Proposal> found = find(workspace, status, number);
		// A full page may be the last one: look at the next to know.
		boolean hasMore = found.size() == PAGE_SIZE && !find(workspace, status, number + 1).isEmpty();
		return new Page(number, hasMore, found.stream().map(ProposalQueries::summary).toList());
	}

	private List<Proposal> find(WorkspaceRef workspace, ProposalStatus status, int page) {
		PageRequest request = PageRequest.of(page, PAGE_SIZE);
		return status == null ? proposals.findByWorkspaceIdOrderByCreatedAtDesc(workspace.workspaceId(), request)
				: proposals.findByWorkspaceIdAndStatusOrderByCreatedAtDesc(workspace.workspaceId(), status, request);
	}

	/**
	 * @throws ApiException 404 if there is no such proposal in this workspace; one of another workspace looks the same
	 */
	@Transactional(readOnly = true)
	public Detail get(WorkspaceRef workspace, UUID id) {
		Proposal proposal = proposals.findByIdAndWorkspaceId(id, workspace.workspaceId())
				.orElseThrow(() -> ApiException.notFound("Proposal " + id + " not found in this workspace"));
		List<ProposedAction> planned = actions.findByProposalIdOrderBySeqAsc(id);
		Map<UUID, ActionResult> done = results.findByActionIdIn(planned.stream().map(ProposedAction::getId).toList())
				.stream().collect(Collectors.toMap(ActionResult::getActionId, Function.identity()));
		List<ActionView> views = planned.stream()
				.map(action -> new ActionView(action.getId(), action.getSeq(), action.getType().name(),
						action.getParams(), action.getJustification(), result(done.get(action.getId()))))
				.toList();
		DecisionView decision = decisions.findByProposalId(id).map(ProposalQueries::decision).orElse(null);
		return new Detail(proposal.getId(), proposal.getStatus().name(), proposal.getGithubRepoId(),
				proposal.getIssueNumber(), proposal.getRunId(), proposal.getAgent(), proposal.getCreatedAt(),
				proposal.getDecidedAt(), proposal.getAppliedAt(), proposal.getSnapshot(), proposal.getJustification(),
				views, decision, currentIssue(workspace, proposal));
	}

	/** The issue as it is now, read when the proposal is opened; GitHub being out of reach is not an error here. */
	private CurrentIssue currentIssue(WorkspaceRef workspace, Proposal proposal) {
		RepoRef repo = workspace.repos().stream().filter(known -> known.githubRepoId() == proposal.getGithubRepoId())
				.findFirst().orElse(null);
		if (repo == null) {
			return null;
		}
		try {
			IssueSnapshot now = IssueSnapshot.from(
					clients.readerFor(workspace.installationId()).getIssue(repo, proposal.getIssueNumber()));
			return new CurrentIssue(now, !now.hash().equals(proposal.getSnapshotHash()));
		}
		catch (GitHubApiException e) {
			return null;
		}
	}

	private static Summary summary(Proposal proposal) {
		JsonNode title = proposal.getSnapshot().get("title");
		return new Summary(proposal.getId(), proposal.getStatus().name(), proposal.getGithubRepoId(),
				proposal.getIssueNumber(), title == null ? null : title.asString(), proposal.getAgent(),
				proposal.getCreatedAt(), proposal.getDecidedAt());
	}

	private static ResultView result(ActionResult result) {
		return result == null ? null : new ResultView(result.getStatus().name(), result.getDetail(),
				result.getGithubRequestId(), result.getExecutedAt());
	}

	private static DecisionView decision(Decision decision) {
		return new DecisionView(decision.getOutcome().name(), decision.getDecidedBy(), decision.getDecidedAt(),
				decision.getComment());
	}
}
