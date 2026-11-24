package cz.cvut.pmassistant.tenant.web;

import java.util.UUID;

import org.springframework.web.bind.annotation.PathVariable;
import org.springframework.web.bind.annotation.PostMapping;
import org.springframework.web.bind.annotation.RestController;

import cz.cvut.pmassistant.tenant.CurrentUser;
import cz.cvut.pmassistant.tenant.WorkspaceAccessService;
import cz.cvut.pmassistant.tenant.WorkspaceRef;
import cz.cvut.pmassistant.tenant.labels.LabelSyncService;
import cz.cvut.pmassistant.tenant.labels.LabelSyncService.SyncResult;

/** The "refresh labels" button of a connected repository. */
@RestController
class LabelSyncController {

	private final WorkspaceAccessService access;
	private final LabelSyncService sync;

	LabelSyncController(WorkspaceAccessService access, LabelSyncService sync) {
		this.access = access;
		this.sync = sync;
	}

	@PostMapping("/api/workspaces/{wid}/repositories/{rid}/labels/sync")
	SyncResult sync(@PathVariable UUID wid, @PathVariable UUID rid, CurrentUser user) {
		WorkspaceRef workspace = access.requireOwned(wid, user);
		return sync.syncRepository(workspace, rid);
	}
}
