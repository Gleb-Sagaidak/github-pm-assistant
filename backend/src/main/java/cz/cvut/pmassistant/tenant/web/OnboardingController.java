package cz.cvut.pmassistant.tenant.web;

import java.net.URI;
import java.util.List;

import org.springframework.beans.factory.annotation.Value;
import org.springframework.http.HttpStatus;
import org.springframework.http.ResponseEntity;
import org.springframework.security.core.Authentication;
import org.springframework.web.bind.annotation.GetMapping;
import org.springframework.web.bind.annotation.PathVariable;
import org.springframework.web.bind.annotation.RequestParam;
import org.springframework.web.bind.annotation.RestController;

import cz.cvut.pmassistant.tenant.InstallationService;
import cz.cvut.pmassistant.tenant.OnboardingService;
import cz.cvut.pmassistant.tenant.OnboardingService.ProjectChoices;
import cz.cvut.pmassistant.tenant.OnboardingService.RepositoryChoice;
import cz.cvut.pmassistant.tenant.UserGitHubAccess;

/**
 * The GitHub steps of connecting a team lead: where to install the App, where GitHub sends them back afterwards
 * (the Setup URL), and the repositories and boards to choose from. An installation id comes from a URL, so it is
 * never trusted: it is checked against what GitHub lists for the user's own token.
 */
@RestController
class OnboardingController {

	private static final String CREATE_WORKSPACE_PAGE = "/workspaces/new";

	record InstallUrl(String url) {
	}

	private final String installUrl;
	private final UserGitHubAccess userGitHub;
	private final InstallationService installations;
	private final OnboardingService onboarding;

	OnboardingController(@Value("${app.github.app-slug}") String appSlug, UserGitHubAccess userGitHub,
			InstallationService installations, OnboardingService onboarding) {
		this.installUrl = installLink(appSlug);
		this.userGitHub = userGitHub;
		this.installations = installations;
		this.onboarding = onboarding;
	}

	@GetMapping("/api/github/install-url")
	InstallUrl installUrl() {
		return new InstallUrl(installUrl);
	}

	/**
	 * @param installationId absent when {@code setup_action=request}: an organization owner still has to approve
	 */
	@GetMapping("/github/setup")
	ResponseEntity<Void> setup(@RequestParam(name = "installation_id", required = false) Long installationId,
			Authentication authentication) {
		if (installationId == null) {
			return redirect(CREATE_WORKSPACE_PAGE + "?pending=true");
		}
		installations.acceptFromSetup(installationId, userGitHub.clientFor(authentication).listInstallations());
		return redirect(CREATE_WORKSPACE_PAGE + "?installation_id=" + installationId);
	}

	/** @param installationId the numeric id from GitHub */
	@GetMapping("/api/github/installations/{installationId}/repositories")
	List<RepositoryChoice> repositories(@PathVariable long installationId, Authentication authentication) {
		return onboarding.repositories(userGitHub.clientFor(authentication), installationId);
	}

	@GetMapping("/api/github/installations/{installationId}/projects")
	ProjectChoices projects(@PathVariable long installationId, Authentication authentication) {
		return onboarding.projects(userGitHub.clientFor(authentication), installationId);
	}

	/**
	 * The page on GitHub where a team lead installs the App.
	 *
	 * @param slugOrUrl the slug of the App ({@code pm-assistant}); a whole App page URL is accepted too, because that
	 *                  is easy to paste into the settings by mistake
	 */
	static String installLink(String slugOrUrl) {
		String trimmed = slugOrUrl.strip().replaceAll("/+$", "");
		return "https://github.com/apps/" + trimmed.substring(trimmed.lastIndexOf('/') + 1) + "/installations/new";
	}

	private static ResponseEntity<Void> redirect(String location) {
		return ResponseEntity.status(HttpStatus.FOUND).location(URI.create(location)).build();
	}
}
