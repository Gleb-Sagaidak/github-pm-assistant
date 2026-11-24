package cz.cvut.pmassistant.tenant.web;

import java.net.URI;
import java.util.List;

import org.springframework.http.ResponseEntity;
import org.springframework.security.core.Authentication;
import org.springframework.web.bind.annotation.GetMapping;
import org.springframework.web.bind.annotation.RequestParam;
import org.springframework.web.bind.annotation.RestController;

import cz.cvut.pmassistant.github.model.Installation;
import cz.cvut.pmassistant.tenant.InstallationService;
import cz.cvut.pmassistant.tenant.UserGitHubAccess;

/**
 * Where GitHub sends the team lead after installing the App (the Setup URL). The installation id in the URL
 * is not trusted: it is checked against what GitHub lists for the user's own token.
 */
@RestController
class SetupCallbackController {

	private static final String CREATE_WORKSPACE_PAGE = "/workspaces/new";

	private final UserGitHubAccess userGitHub;
	private final InstallationService installations;

	SetupCallbackController(UserGitHubAccess userGitHub, InstallationService installations) {
		this.userGitHub = userGitHub;
		this.installations = installations;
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
		List<Installation> visible = userGitHub.clientFor(authentication).listInstallations();
		installations.acceptFromSetup(installationId, visible);
		return redirect(CREATE_WORKSPACE_PAGE + "?installation_id=" + installationId);
	}

	private static ResponseEntity<Void> redirect(String location) {
		return ResponseEntity.status(302).location(URI.create(location)).build();
	}
}
