package cz.cvut.pmassistant.tenant.web;

import java.util.List;
import java.util.UUID;

import org.springframework.web.bind.annotation.GetMapping;
import org.springframework.web.bind.annotation.PathVariable;
import org.springframework.web.bind.annotation.PostMapping;
import org.springframework.web.bind.annotation.PutMapping;
import org.springframework.web.bind.annotation.RequestBody;
import org.springframework.web.bind.annotation.RequestMapping;
import org.springframework.web.bind.annotation.RestController;

import cz.cvut.pmassistant.tenant.CurrentUser;
import cz.cvut.pmassistant.tenant.WorkspaceAccessService;
import cz.cvut.pmassistant.tenant.WorkspaceRef;
import cz.cvut.pmassistant.tenant.labels.RepositoryLabelService;
import cz.cvut.pmassistant.tenant.labels.RepositoryLabelService.RepositoryLabels;
import cz.cvut.pmassistant.tenant.labels.RepositoryLabelService.RoleAssignment;

/** The labels of a connected repository, their roles, and the confirmation of the roles. */
@RestController
@RequestMapping("/api/workspaces/{wid}/repositories/{rid}/labels")
class RepositoryLabelController {

	private final WorkspaceAccessService access;
	private final RepositoryLabelService labels;

	RepositoryLabelController(WorkspaceAccessService access, RepositoryLabelService labels) {
		this.access = access;
		this.labels = labels;
	}

	@GetMapping
	RepositoryLabels list(@PathVariable UUID wid, @PathVariable UUID rid, CurrentUser user) {
		WorkspaceRef workspace = access.requireOwned(wid, user);
		return labels.list(workspace, rid);
	}

	/** Sets the roles of the labels in the body; the others stay as they are. */
	@PutMapping
	RepositoryLabels assign(@PathVariable UUID wid, @PathVariable UUID rid, @RequestBody List<RoleAssignment> roles,
			CurrentUser user) {
		WorkspaceRef workspace = access.requireOwned(wid, user);
		return labels.assign(workspace, rid, roles);
	}

	@PostMapping("/confirm")
	RepositoryLabels confirm(@PathVariable UUID wid, @PathVariable UUID rid, CurrentUser user) {
		WorkspaceRef workspace = access.requireOwned(wid, user);
		return labels.confirm(workspace, rid, user);
	}
}
