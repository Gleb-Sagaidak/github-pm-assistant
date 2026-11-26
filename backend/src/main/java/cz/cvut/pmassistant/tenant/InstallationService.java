package cz.cvut.pmassistant.tenant;

import java.time.Clock;
import java.time.Instant;
import java.util.List;

import org.springframework.http.HttpStatus;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;

import cz.cvut.pmassistant.api.ApiException;
import cz.cvut.pmassistant.github.model.Installation;
import cz.cvut.pmassistant.tenant.persistence.GitHubInstallation;
import cz.cvut.pmassistant.tenant.persistence.GitHubInstallationRepository;

/** Keeps our record of the App's installations in step with what GitHub shows. */
@Service
public class InstallationService {

	private final GitHubInstallationRepository installations;
	private final Clock clock;

	InstallationService(GitHubInstallationRepository installations, Clock clock) {
		this.installations = installations;
		this.clock = clock;
	}

	/**
	 * Stores the installation GitHub sent the user back from. The id comes from a URL, so it is accepted only if
	 * it is in the list of installations that GitHub itself returned for this user's token.
	 *
	 * @param userInstallations what {@code GET /user/installations} returned for the signed-in user
	 * @throws ApiException 403 if the id is not in that list; nothing is stored then
	 */
	@Transactional
	public GitHubInstallation acceptFromSetup(long githubInstallationId, List<Installation> userInstallations) {
		Installation visible = visible(userInstallations, githubInstallationId);
		Instant now = clock.instant();
		GitHubInstallation entity = installations.findByGithubInstallationId(githubInstallationId).orElse(null);
		if (entity == null) {
			entity = GitHubInstallation.seen(visible, now);
		}
		else {
			entity.refresh(visible, now);
		}
		return installations.save(entity);
	}

	/**
	 * The installation with this id among those GitHub lists for the signed-in user. An installation id comes from a
	 * URL anyone can edit, so it is never trusted on its own.
	 *
	 * @throws ApiException 403 if the user cannot access the installation
	 */
	static Installation visible(List<Installation> userInstallations, long githubInstallationId) {
		return userInstallations.stream().filter(candidate -> candidate.id() == githubInstallationId).findFirst()
				.orElseThrow(() -> new ApiException(HttpStatus.FORBIDDEN,
						"This installation does not belong to your GitHub account",
						"Installation " + githubInstallationId + " is not accessible to this user"));
	}

	/**
	 * Called when GitHub answers 404 or 401 for the token of an installation: it was uninstalled. Nothing polls
	 * for this; the installation is found out the first time somebody needs it.
	 */
	@Transactional
	public void markRemoved(long githubInstallationId) {
		installations.findByGithubInstallationId(githubInstallationId).ifPresent(installation -> {
			installation.markRemoved(clock.instant());
			installations.save(installation);
		});
	}
}
