package cz.cvut.pmassistant.tenant.persistence;

import java.util.Optional;
import java.util.UUID;

import org.springframework.data.repository.Repository;

/** Users. Like every repository here it extends the bare {@link Repository}; queries are added when needed. */
public interface AppUserRepository extends Repository<AppUser, UUID> {

	AppUser save(AppUser user);

	Optional<AppUser> findByGithubUserId(long githubUserId);
}
