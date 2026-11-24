package cz.cvut.pmassistant.tenant.labels;

import java.util.List;
import java.util.UUID;

import org.springframework.data.repository.Repository;

/**
 * Labels, always asked for through the id of their connected repository, which belongs to one workspace. Bare
 * {@link Repository} like the others: there is no way to fetch a label by its own id alone.
 */
public interface RepositoryLabelRepository extends Repository<RepositoryLabel, UUID> {

	RepositoryLabel save(RepositoryLabel label);

	List<RepositoryLabel> findByWorkspaceRepositoryId(UUID workspaceRepositoryId);
}
