package cz.cvut.pmassistant.tenant.web;

import java.net.URI;
import java.util.List;
import java.util.UUID;

import org.springframework.http.ResponseEntity;
import org.springframework.security.core.Authentication;
import org.springframework.web.bind.annotation.GetMapping;
import org.springframework.web.bind.annotation.PathVariable;
import org.springframework.web.bind.annotation.PostMapping;
import org.springframework.web.bind.annotation.RequestBody;
import org.springframework.web.bind.annotation.RestController;

import cz.cvut.pmassistant.tenant.CurrentUser;
import cz.cvut.pmassistant.tenant.UserGitHubAccess;
import cz.cvut.pmassistant.tenant.WorkspaceAccessService;
import cz.cvut.pmassistant.tenant.WorkspaceService;
import cz.cvut.pmassistant.tenant.WorkspaceService.CreateWorkspace;
import cz.cvut.pmassistant.tenant.WorkspaceView;

import jakarta.validation.Valid;
import jakarta.validation.constraints.NotBlank;
import jakarta.validation.constraints.NotEmpty;
import jakarta.validation.constraints.Size;

/** Creating a workspace and looking at your own. */
@RestController
class WorkspaceController {

	/** The body of {@code POST /api/workspaces}. */
	record CreateWorkspaceRequest(@NotBlank @Size(max = 200) String name, long installationId,
			@NotEmpty List<Long> repoIds, Integer projectNumber) {
	}

	private final WorkspaceService workspaces;
	private final WorkspaceAccessService access;
	private final UserGitHubAccess userGitHub;

	WorkspaceController(WorkspaceService workspaces, WorkspaceAccessService access, UserGitHubAccess userGitHub) {
		this.workspaces = workspaces;
		this.access = access;
		this.userGitHub = userGitHub;
	}

	@PostMapping("/api/workspaces")
	ResponseEntity<WorkspaceView> create(@Valid @RequestBody CreateWorkspaceRequest request, CurrentUser user,
			Authentication authentication) {
		WorkspaceView created = workspaces.create(user, userGitHub.clientFor(authentication),
				new CreateWorkspace(request.name(), request.installationId(), request.repoIds(),
						request.projectNumber()));
		return ResponseEntity.created(URI.create("/api/workspaces/" + created.id())).body(created);
	}

	@GetMapping("/api/workspaces")
	List<WorkspaceView> mine(CurrentUser user) {
		return workspaces.listOwnedBy(user.appUserId());
	}

	@GetMapping("/api/workspaces/{wid}")
	WorkspaceView one(@PathVariable UUID wid, CurrentUser user) {
		access.requireOwned(wid, user);
		return workspaces.get(wid, user.appUserId());
	}
}
