package cz.cvut.pmassistant.tenant;

import java.util.Set;
import java.util.UUID;
import java.util.stream.Collectors;

import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;

import cz.cvut.pmassistant.api.ApiException;
import cz.cvut.pmassistant.github.model.ProjectRef;
import cz.cvut.pmassistant.github.model.RepoRef;
import cz.cvut.pmassistant.tenant.persistence.GitHubInstallation;
import cz.cvut.pmassistant.tenant.persistence.GitHubInstallationRepository;
import cz.cvut.pmassistant.tenant.persistence.Workspace;
import cz.cvut.pmassistant.tenant.persistence.WorkspaceRepo;
import cz.cvut.pmassistant.tenant.persistence.WorkspaceRepoRepository;
import cz.cvut.pmassistant.tenant.persistence.WorkspaceRepository;

/**
 * The one place that decides who may open a workspace: its owner. Every request under
 * {@code /api/workspaces/{wid}} passes through {@link #requireOwned} before its handler runs (see
 * {@code WorkspaceGuard}).
 */
@Service
public class WorkspaceAccessService {

	private final WorkspaceRepository workspaces;
	private final WorkspaceRepoRepository repos;
	private final GitHubInstallationRepository installations;

	WorkspaceAccessService(WorkspaceRepository workspaces, WorkspaceRepoRepository repos,
			GitHubInstallationRepository installations) {
		this.workspaces = workspaces;
		this.repos = repos;
		this.installations = installations;
	}

	/**
	 * @return what an agent run may touch in this workspace
	 * @throws ApiException 404 if there is no such workspace for this user: missing, archived or someone else's
	 */
	@Transactional(readOnly = true)
	public WorkspaceRef requireOwned(UUID workspaceId, CurrentUser user) {
		Workspace workspace = workspaces.findByIdAndOwnerId(workspaceId, user.appUserId())
				.filter(found -> found.getArchivedAt() == null)
				.orElseThrow(() -> ApiException.notFound("Workspace " + workspaceId + " not found"));
		GitHubInstallation installation = installations.findById(workspace.getInstallationId())
				.orElseThrow(() -> new IllegalStateException("Workspace " + workspaceId + " has no installation"));
		Set<RepoRef> repoRefs = repos.findByWorkspaceId(workspaceId).stream().map(WorkspaceRepo::toRepoRef)
				.collect(Collectors.toSet());
		ProjectRef project = workspace.getProjectNumber() == null ? null
				: new ProjectRef(installation.getAccountLogin(), workspace.getProjectNumber());
		return new WorkspaceRef(workspaceId, installation.getGithubInstallationId(), repoRefs, project);
	}
}
