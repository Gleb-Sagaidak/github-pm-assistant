package cz.cvut.pmassistant.tenant;

import java.time.Clock;
import java.time.Instant;
import java.util.ArrayList;
import java.util.HashMap;
import java.util.LinkedHashMap;
import java.util.LinkedHashSet;
import java.util.List;
import java.util.Map;
import java.util.Set;
import java.util.UUID;

import org.springframework.context.ApplicationEventPublisher;
import org.springframework.dao.DataIntegrityViolationException;
import org.springframework.http.HttpStatus;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;

import cz.cvut.pmassistant.api.ApiException;
import cz.cvut.pmassistant.audit.AuditEvent;
import cz.cvut.pmassistant.audit.AuditEventType;
import cz.cvut.pmassistant.audit.AuditLog;
import cz.cvut.pmassistant.github.GitHubUserClient;
import cz.cvut.pmassistant.github.model.ProjectSummary;
import cz.cvut.pmassistant.github.model.RepoRef;
import cz.cvut.pmassistant.github.model.Repository;
import cz.cvut.pmassistant.tenant.OnboardingService.ProjectChoices;
import cz.cvut.pmassistant.tenant.WorkspaceView.RepositoryView;
import cz.cvut.pmassistant.tenant.persistence.AccountType;
import cz.cvut.pmassistant.tenant.persistence.GitHubInstallation;
import cz.cvut.pmassistant.tenant.persistence.GitHubInstallationRepository;
import cz.cvut.pmassistant.tenant.persistence.Workspace;
import cz.cvut.pmassistant.tenant.persistence.WorkspaceRepo;
import cz.cvut.pmassistant.tenant.persistence.WorkspaceRepoRepository;
import cz.cvut.pmassistant.tenant.persistence.WorkspaceRepository;

/** Creates workspaces and shows them to their owner. */
@Service
public class WorkspaceService {

	/**
	 * What the team lead chose in the "create a workspace" steps.
	 *
	 * @param installationId the numeric GitHub id of the installation
	 * @param repoIds        numeric GitHub ids of the repositories
	 * @param projectNumber  the board, or null for none
	 */
	public record CreateWorkspace(String name, long installationId, List<Long> repoIds, Integer projectNumber) {
	}

	/** Why a workspace cannot be created as asked. The reason decides the status of the answer and is part of it. */
	public enum Reason {
		/** The repository is not visible to the user in this installation, or the user is not a maintainer. */
		REPOSITORY_NOT_PERMITTED(HttpStatus.FORBIDDEN),
		/** The repository already belongs to a workspace. */
		REPOSITORY_TAKEN(HttpStatus.CONFLICT),
		/** The installation was removed or suspended on GitHub. */
		INSTALLATION_UNUSABLE(HttpStatus.CONFLICT),
		/** The board does not exist, or the App cannot read it. */
		PROJECT_NOT_AVAILABLE(HttpStatus.BAD_REQUEST);

		private final HttpStatus status;

		Reason(HttpStatus status) {
			this.status = status;
		}

		ApiException because(String detail) {
			return new ApiException(status, detail).with("reason", name());
		}
	}

	private final WorkspaceRepository workspaces;
	private final WorkspaceRepoRepository repos;
	private final GitHubInstallationRepository installations;
	private final InstallationService installationService;
	private final OnboardingService onboarding;
	private final AuditLog audit;
	private final ApplicationEventPublisher events;
	private final Clock clock;

	WorkspaceService(WorkspaceRepository workspaces, WorkspaceRepoRepository repos,
			GitHubInstallationRepository installations, InstallationService installationService,
			OnboardingService onboarding, AuditLog audit, ApplicationEventPublisher events, Clock clock) {
		this.workspaces = workspaces;
		this.repos = repos;
		this.installations = installations;
		this.installationService = installationService;
		this.onboarding = onboarding;
		this.audit = audit;
		this.events = events;
		this.clock = clock;
	}

	/**
	 * Creates a workspace owned by {@code user}. Everything is checked with what GitHub shows for the user's own
	 * token, so nobody can connect repositories they do not maintain, and either everything is stored or nothing.
	 *
	 * @throws ApiException 403 if the installation is not one of the user's; the status of the {@link Reason} if a
	 *                      repository, the installation or the board is refused
	 */
	@Transactional
	public WorkspaceView create(CurrentUser user, GitHubUserClient userClient, CreateWorkspace command) {
		GitHubInstallation installation = installationService.acceptFromSetup(command.installationId(),
				userClient.listInstallations());
		if (!installation.isUsable()) {
			throw Reason.INSTALLATION_UNUSABLE.because("The installation was removed or suspended on GitHub");
		}
		List<RepoRef> refs = chooseRepositories(userClient, command);
		String projectNodeId = command.projectNumber() == null ? null
				: boardNodeId(userClient, installation, command.projectNumber());

		Instant now = clock.instant();
		Workspace workspace = workspaces.save(Workspace.create(command.name().strip(), installation.getId(),
				projectNodeId, command.projectNumber(), user.appUserId(), now));
		List<WorkspaceRepo> connected = new ArrayList<>();
		try {
			for (RepoRef ref : refs) {
				connected.add(repos.saveAndFlush(WorkspaceRepo.connect(workspace.getId(), ref, now)));
			}
		}
		catch (DataIntegrityViolationException e) {
			// Another request connected the repository between our check and our write.
			throw Reason.REPOSITORY_TAKEN.because("A repository is already in a workspace");
		}

		audit.record(AuditEvent.of(AuditEventType.WORKSPACE_CREATED, workspace.getId(), user.login(),
				auditPayload(workspace, command, refs)));
		events.publishEvent(new WorkspaceCreated(workspace.getId(), installation.getGithubInstallationId(), refs));
		return view(workspace, installation, connected);
	}

	/** The user's own workspaces, newest first. */
	@Transactional(readOnly = true)
	public List<WorkspaceView> listOwnedBy(UUID ownerId) {
		return workspaces.findByOwnerIdAndArchivedAtIsNullOrderByCreatedAtDesc(ownerId).stream()
				.map(this::view).toList();
	}

	/**
	 * @throws ApiException 404 if the workspace is not this user's
	 */
	@Transactional(readOnly = true)
	public WorkspaceView get(UUID workspaceId, UUID ownerId) {
		return workspaces.findByIdAndOwnerId(workspaceId, ownerId).filter(found -> found.getArchivedAt() == null)
				.map(this::view).orElseThrow(() -> ApiException.notFound("Workspace " + workspaceId + " not found"));
	}

	private List<RepoRef> chooseRepositories(GitHubUserClient userClient, CreateWorkspace command) {
		Map<Long, Repository> available = new LinkedHashMap<>();
		for (Repository repo : userClient.listInstallationRepositories(command.installationId())) {
			available.put(repo.id(), repo);
		}
		Set<Long> wanted = new LinkedHashSet<>(command.repoIds());
		List<RepoRef> refs = new ArrayList<>();
		for (Long id : wanted) {
			Repository repo = available.get(id);
			if (repo == null || !repo.isMaintainedByUser()) {
				throw Reason.REPOSITORY_NOT_PERMITTED.because("Repository " + id + " is not available to you as a maintainer");
			}
			refs.add(new RepoRef(repo.id(), repo.owner().login(), repo.name()));
		}
		if (!repos.findByGithubRepoIdIn(wanted).isEmpty()) {
			throw Reason.REPOSITORY_TAKEN.because("A repository is already in a workspace");
		}
		return refs;
	}

	private String boardNodeId(GitHubUserClient userClient, GitHubInstallation installation, int number) {
		if (installation.getAccountType() != AccountType.ORGANIZATION) {
			throw Reason.PROJECT_NOT_AVAILABLE.because("Boards of a personal account cannot be read");
		}
		ProjectChoices choices = onboarding.projects(userClient, installation.getGithubInstallationId());
		if (choices.unavailableReason() != null) {
			throw Reason.PROJECT_NOT_AVAILABLE.because(choices.unavailableReason());
		}
		return choices.projects().stream().filter(board -> board.number() == number).findFirst()
				.map(ProjectSummary::nodeId)
				.orElseThrow(() -> Reason.PROJECT_NOT_AVAILABLE.because("Board " + number + " was not found"));
	}

	private static Map<String, Object> auditPayload(Workspace workspace, CreateWorkspace command,
			List<RepoRef> refs) {
		Map<String, Object> payload = new HashMap<>();
		payload.put("name", workspace.getName());
		payload.put("installationId", command.installationId());
		payload.put("repoIds", refs.stream().map(RepoRef::githubRepoId).toList());
		if (command.projectNumber() != null) {
			payload.put("projectNumber", command.projectNumber());
		}
		return payload;
	}

	private WorkspaceView view(Workspace workspace) {
		GitHubInstallation installation = installations.findById(workspace.getInstallationId())
				.orElseThrow(() -> new IllegalStateException("Workspace " + workspace.getId() + " has no installation"));
		return view(workspace, installation, repos.findByWorkspaceId(workspace.getId()));
	}

	private static WorkspaceView view(Workspace workspace, GitHubInstallation installation,
			List<WorkspaceRepo> connected) {
		List<RepositoryView> repositories = connected.stream().map(repo -> new RepositoryView(repo.getGithubRepoId(),
				repo.getId(), repo.getOwner(), repo.getName(), repo.getLabelsConfirmedAt() != null)).toList();
		return new WorkspaceView(workspace.getId(), workspace.getName(), installation.getGithubInstallationId(),
				installation.getAccountLogin(), installation.isUsable(), workspace.getProjectNumber(), repositories,
				workspace.getCreatedAt());
	}
}
