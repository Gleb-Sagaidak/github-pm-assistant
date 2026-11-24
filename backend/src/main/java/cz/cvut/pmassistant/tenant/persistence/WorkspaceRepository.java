package cz.cvut.pmassistant.tenant.persistence;

import java.util.List;
import java.util.Optional;
import java.util.UUID;

import org.springframework.data.repository.Repository;

/**
 * Workspaces, always asked for together with their owner. It extends the bare {@link Repository} on purpose:
 * no {@code findById(id)} exists, so a workspace of another user cannot be reached by guessing its id.
 */
public interface WorkspaceRepository extends Repository<Workspace, UUID> {

	Workspace save(Workspace workspace);

	/** The workspace if it exists and belongs to this user; a foreign id looks the same as an unknown one. */
	Optional<Workspace> findByIdAndOwnerId(UUID id, UUID ownerId);

	/** The user's own workspaces that are not archived, newest first. */
	List<Workspace> findByOwnerIdAndArchivedAtIsNullOrderByCreatedAtDesc(UUID ownerId);
}
