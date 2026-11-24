package cz.cvut.pmassistant.tenant.persistence;

import java.util.Collection;
import java.util.List;
import java.util.UUID;

import org.springframework.data.repository.Repository;

/** The repositories of workspaces. Queries are added only together with a workspace to filter by. */
public interface WorkspaceRepoRepository extends Repository<WorkspaceRepo, UUID> {

	WorkspaceRepo save(WorkspaceRepo repo);

	/** Writes at once, so a repository that another workspace took a moment ago fails here and not at commit. */
	WorkspaceRepo saveAndFlush(WorkspaceRepo repo);

	List<WorkspaceRepo> findByWorkspaceId(UUID workspaceId);

	/** Which of these repositories are already in some workspace, whichever it is. */
	List<WorkspaceRepo> findByGithubRepoIdIn(Collection<Long> githubRepoIds);
}
