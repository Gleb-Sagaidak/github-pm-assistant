package cz.cvut.pmassistant.tenant.persistence;

import java.util.UUID;

import org.springframework.data.repository.Repository;

/**
 * Workspaces, always asked for together with their owner. It extends the bare {@link Repository} on purpose:
 * no {@code findById(id)} exists, so a workspace of another user cannot be reached by guessing its id.
 */
public interface WorkspaceRepository extends Repository<Workspace, UUID> {

	Workspace save(Workspace workspace);
}
