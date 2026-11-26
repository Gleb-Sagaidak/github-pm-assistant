package cz.cvut.pmassistant.tenant.persistence;

import java.util.Collection;
import java.util.List;
import java.util.Optional;
import java.util.UUID;

import org.springframework.data.repository.Repository;

import cz.cvut.pmassistant.api.ApiException;

/** The repositories of workspaces. Queries are added only together with a workspace to filter by. */
public interface WorkspaceRepoRepository extends Repository<WorkspaceRepo, UUID> {

	WorkspaceRepo save(WorkspaceRepo repo);

	/** Writes at once, so a repository that another workspace took a moment ago fails here and not at commit. */
	WorkspaceRepo saveAndFlush(WorkspaceRepo repo);

	List<WorkspaceRepo> findByWorkspaceId(UUID workspaceId);

	Optional<WorkspaceRepo> findByIdAndWorkspaceId(UUID id, UUID workspaceId);

	Optional<WorkspaceRepo> findByGithubRepoIdAndWorkspaceId(long githubRepoId, UUID workspaceId);

	/** Which of these repositories are already in some workspace, whichever it is. */
	List<WorkspaceRepo> findByGithubRepoIdIn(Collection<Long> githubRepoIds);

	/**
	 * The repository connected to this workspace under our id.
	 *
	 * @throws ApiException 404 if there is none; a repository of another workspace gives the same answer
	 */
	default WorkspaceRepo getInWorkspace(UUID id, UUID workspaceId) {
		return findByIdAndWorkspaceId(id, workspaceId)
				.orElseThrow(() -> ApiException.notFound("Repository " + id + " not found in this workspace"));
	}
}
