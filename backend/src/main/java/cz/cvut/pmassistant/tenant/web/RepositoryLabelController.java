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
import cz.cvut.pmassistant.tenant.WorkspaceRef;
import cz.cvut.pmassistant.tenant.labels.LabelSyncService;
import cz.cvut.pmassistant.tenant.labels.LabelSyncService.SyncResult;
import cz.cvut.pmassistant.tenant.labels.RepositoryLabelService;
import cz.cvut.pmassistant.tenant.labels.RepositoryLabelService.RepositoryLabels;
import cz.cvut.pmassistant.tenant.labels.RepositoryLabelService.RoleAssignment;

/** The labels of a connected repository: refreshing them from GitHub, their roles, and confirming the roles. */
@RestController
@RequestMapping("/api/workspaces/{wid}/repositories/{rid}/labels")
class RepositoryLabelController {

	private final RepositoryLabelService labels;
	private final LabelSyncService sync;

	RepositoryLabelController(RepositoryLabelService labels, LabelSyncService sync) {
		this.labels = labels;
		this.sync = sync;
	}

	@GetMapping
	RepositoryLabels list(WorkspaceRef workspace, @PathVariable UUID rid) {
		return labels.list(workspace, rid);
	}

	/** Sets the roles of the labels in the body; the others stay as they are. */
	@PutMapping
	RepositoryLabels assign(WorkspaceRef workspace, @PathVariable UUID rid, @RequestBody List<RoleAssignment> roles) {
		return labels.assign(workspace, rid, roles);
	}

	@PostMapping("/confirm")
	RepositoryLabels confirm(WorkspaceRef workspace, @PathVariable UUID rid, CurrentUser user) {
		return labels.confirm(workspace, rid, user);
	}

	/** The "refresh labels" button: what the synchronization with GitHub changed. */
	@PostMapping("/sync")
	SyncResult sync(WorkspaceRef workspace, @PathVariable UUID rid) {
		return sync.syncRepository(workspace, rid);
	}
}
