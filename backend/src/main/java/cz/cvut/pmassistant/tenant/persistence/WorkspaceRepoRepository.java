package cz.cvut.pmassistant.tenant.persistence;

import java.util.UUID;

import org.springframework.data.repository.Repository;

/** The repositories of workspaces. Queries are added only together with a workspace to filter by. */
public interface WorkspaceRepoRepository extends Repository<WorkspaceRepo, UUID> {

	WorkspaceRepo save(WorkspaceRepo repo);
}
