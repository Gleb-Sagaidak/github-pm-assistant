package cz.cvut.pmassistant.tenant.persistence;

import java.util.Optional;
import java.util.UUID;

import org.springframework.data.repository.Repository;

/** Installations. Who may use one is decided through the workspaces that sit on it, not here. */
public interface GitHubInstallationRepository extends Repository<GitHubInstallation, UUID> {

	GitHubInstallation save(GitHubInstallation installation);

	Optional<GitHubInstallation> findById(UUID id);

	Optional<GitHubInstallation> findByGithubInstallationId(long githubInstallationId);
}
