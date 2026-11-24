package cz.cvut.pmassistant.audit.persistence;

import java.util.List;
import java.util.UUID;

import org.springframework.data.repository.Repository;

/**
 * Audit events. It extends the bare {@link Repository} and offers only adding and reading within a workspace:
 * there is no update and no delete.
 */
public interface AuditEntryRepository extends Repository<AuditEntry, Long> {

	AuditEntry save(AuditEntry entry);

	/** The events of one workspace, oldest first. */
	List<AuditEntry> findByWorkspaceIdOrderByIdAsc(UUID workspaceId);
}
