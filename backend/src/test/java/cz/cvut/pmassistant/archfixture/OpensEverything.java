package cz.cvut.pmassistant.archfixture;

import java.util.UUID;

import org.springframework.data.repository.CrudRepository;
import org.springframework.data.repository.NoRepositoryBean;

/**
 * Deliberately breaks the repository rule: a {@code CrudRepository} offers {@code findById} without a workspace.
 * It is never used and is left out of the real analysis; {@code @NoRepositoryBean} keeps Spring Data from
 * turning it into a bean.
 */
@NoRepositoryBean
public interface OpensEverything extends CrudRepository<Object, UUID> {
}
