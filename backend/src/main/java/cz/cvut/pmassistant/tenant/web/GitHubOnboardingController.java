package cz.cvut.pmassistant.tenant.web;

import org.springframework.beans.factory.annotation.Value;
import org.springframework.web.bind.annotation.GetMapping;
import org.springframework.web.bind.annotation.RestController;

/** The GitHub steps of connecting a team lead: where to install the App. */
@RestController
class GitHubOnboardingController {

	private final String installUrl;

	GitHubOnboardingController(@Value("${app.github.app-slug}") String appSlug) {
		this.installUrl = InstallLink.forApp(appSlug);
	}

	record InstallUrl(String url) {
	}

	@GetMapping("/api/github/install-url")
	InstallUrl installUrl() {
		return new InstallUrl(installUrl);
	}
}
