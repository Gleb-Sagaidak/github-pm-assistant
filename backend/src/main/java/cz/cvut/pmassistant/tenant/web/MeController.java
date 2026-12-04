package cz.cvut.pmassistant.tenant.web;

import java.util.List;
import java.util.UUID;

import org.springframework.security.core.annotation.AuthenticationPrincipal;
import org.springframework.security.oauth2.core.user.OAuth2User;
import org.springframework.web.bind.annotation.GetMapping;
import org.springframework.web.bind.annotation.RestController;

import cz.cvut.pmassistant.tenant.CurrentUser;
import cz.cvut.pmassistant.tenant.WorkspaceService;

/** Who is signed in and which workspaces they own: what the header and the workspace switcher of the UI need. */
@RestController
class MeController {

	/** @param avatarUrl taken from the GitHub profile at sign-in; null if GitHub gave none */
	record Me(String login, String name, String avatarUrl, List<WorkspaceBrief> workspaces) {
	}

	record WorkspaceBrief(UUID id, String name) {
	}

	private final WorkspaceService workspaces;

	MeController(WorkspaceService workspaces) {
		this.workspaces = workspaces;
	}

	@GetMapping("/api/me")
	Me me(CurrentUser user, @AuthenticationPrincipal OAuth2User principal) {
		List<WorkspaceBrief> owned = workspaces.listOwnedBy(user.appUserId()).stream()
				.map(workspace -> new WorkspaceBrief(workspace.id(), workspace.name())).toList();
		return new Me(user.login(), principal.getAttribute("name"), principal.getAttribute("avatar_url"), owned);
	}
}
