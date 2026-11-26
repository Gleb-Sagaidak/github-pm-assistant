package cz.cvut.pmassistant.agent.run;

import java.util.UUID;

import org.springframework.web.bind.annotation.PathVariable;
import org.springframework.web.bind.annotation.PostMapping;
import org.springframework.web.bind.annotation.RestController;

import cz.cvut.pmassistant.tenant.CurrentUser;
import cz.cvut.pmassistant.tenant.WorkspaceAccessService;
import cz.cvut.pmassistant.tenant.WorkspaceRef;

/** The "suggest roles" button of a repository: owner only. */
@RestController
class SuggestRolesController {

	private final WorkspaceAccessService access;
	private final SuggestRolesService suggestions;

	SuggestRolesController(WorkspaceAccessService access, SuggestRolesService suggestions) {
		this.access = access;
		this.suggestions = suggestions;
	}

	@PostMapping("/api/workspaces/{wid}/repositories/{rid}/labels/suggest-roles")
	SuggestRolesService.Result suggest(@PathVariable UUID wid, @PathVariable UUID rid, CurrentUser user) {
		WorkspaceRef workspace = access.requireOwned(wid, user);
		return suggestions.suggest(workspace, user, rid);
	}
}
