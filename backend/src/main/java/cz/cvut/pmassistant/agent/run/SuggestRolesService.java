package cz.cvut.pmassistant.agent.run;

import java.time.Clock;
import java.util.List;
import java.util.Map;
import java.util.UUID;

import org.springframework.context.annotation.Lazy;
import org.springframework.stereotype.Service;

import cz.cvut.pmassistant.agent.quota.RunQuotaService;
import cz.cvut.pmassistant.agent.triage.LabelRoleSuggester;
import cz.cvut.pmassistant.agent.triage.LabelUsage;
import cz.cvut.pmassistant.audit.AuditEvent;
import cz.cvut.pmassistant.audit.AuditEventType;
import cz.cvut.pmassistant.audit.AuditLog;
import cz.cvut.pmassistant.github.GitHubClients;
import cz.cvut.pmassistant.github.http.GitHubApiException;
import cz.cvut.pmassistant.github.model.RepoRef;
import cz.cvut.pmassistant.tenant.CurrentUser;
import cz.cvut.pmassistant.tenant.RepositoryNotFoundException;
import cz.cvut.pmassistant.tenant.WorkspaceRef;
import cz.cvut.pmassistant.tenant.labels.LabelSyncService;
import cz.cvut.pmassistant.tenant.labels.RepositoryLabelService;
import cz.cvut.pmassistant.tenant.labels.RepositoryLabelService.RepositoryLabels;
import cz.cvut.pmassistant.tenant.labels.RepositoryLabelService.Suggested;
import cz.cvut.pmassistant.tenant.persistence.WorkspaceRepo;
import cz.cvut.pmassistant.tenant.persistence.WorkspaceRepoRepository;

/**
 * Asks a model for a first draft of the roles of a repository's labels, so the team lead only has to correct it.
 * Runs in the request (it is one model call). The suggestions are stored as suggestions and the repository is no
 * longer confirmed: triage stays refused until a person confirms.
 */
@Service
public class SuggestRolesService {

	/** @param runId the run that recorded the model call, with its steps and tokens */
	public record Result(RepositoryLabels labels, UUID runId, int applied, int skipped) {
	}

	private final WorkspaceRepoRepository repos;
	private final RepositoryLabelService labels;
	private final LabelSyncService labelSync;
	private final RunQuotaService quota;
	private final LabelRoleSuggester suggester;
	private final AuditLog audit;
	private final GitHubClients clients;
	private final Clock clock;

	SuggestRolesService(WorkspaceRepoRepository repos, RepositoryLabelService labels, LabelSyncService labelSync,
			RunQuotaService quota, LabelRoleSuggester suggester, AuditLog audit, @Lazy GitHubClients clients,
			Clock clock) {
		this.repos = repos;
		this.labels = labels;
		this.labelSync = labelSync;
		this.quota = quota;
		this.suggester = suggester;
		this.audit = audit;
		this.clients = clients;
		this.clock = clock;
	}

	/**
	 * @throws RepositoryNotFoundException   if the repository is not connected to this workspace
	 * @throws RunRejectedException          if the quota, the limit of runs or the installation forbids a run
	 * @throws GitHubApiException            if GitHub could not be asked for the labels or the issues
	 * @throws NoLabelsException             if the repository has no labels
	 * @throws RoleSuggestionFailedException if the model gave no usable answer; nothing is changed then
	 */
	public Result suggest(WorkspaceRef workspace, CurrentUser user, UUID repositoryId) {
		WorkspaceRepo repo = repos.findByWorkspaceId(workspace.workspaceId()).stream()
				.filter(candidate -> candidate.getId().equals(repositoryId)).findFirst()
				.orElseThrow(() -> new RepositoryNotFoundException(repositoryId));
		RunQuotaService.Decision decision = quota.checkCanStart(workspace, user.login());
		if (!decision.allowed()) {
			throw new RunRejectedException(decision);
		}

		labelSync.syncRepository(workspace, repositoryId);
		RepoRef repoRef = repo.toRepoRef();
		LabelUsage usage = LabelUsage.of(clients.readerFor(workspace.installationId()), repoRef, clock.instant());
		List<LabelRoleSuggester.Candidate> candidates = labels.list(workspace, repositoryId).labels().stream()
				.filter(label -> !label.removed())
				.map(label -> new LabelRoleSuggester.Candidate(label.name(), label.description(),
						usage.uses(label.name())))
				.toList();
		if (candidates.isEmpty()) {
			throw new NoLabelsException(repoRef.fullName());
		}

		LabelRoleSuggester.Outcome outcome = suggester.suggest(workspace, user.appUserId(), repoRef, candidates,
				usage.sampleSize());
		if (outcome instanceof LabelRoleSuggester.Outcome.Failed failed) {
			throw new RoleSuggestionFailedException(failed.runId(), failed.reason(), failed.detail());
		}
		LabelRoleSuggester.Outcome.Suggested suggested = (LabelRoleSuggester.Outcome.Suggested) outcome;

		Suggested stored = labels.applySuggestions(workspace, repositoryId, suggested.suggestions());
		audit.record(new AuditEvent(workspace.workspaceId(), AuditEventType.LABEL_ROLES_SUGGESTED, user.login(),
				suggested.runId(), null, null, Map.of("repository", repoRef.fullName(), "applied", stored.applied(),
						"skipped", stored.skipped())));
		return new Result(stored.labels(), suggested.runId(), stored.applied(), stored.skipped());
	}

	/** The repository has no labels, so there is nothing to classify. */
	public static class NoLabelsException extends RuntimeException {

		public NoLabelsException(String repository) {
			super(repository + " has no labels on GitHub, so there are no roles to suggest");
		}
	}
}
