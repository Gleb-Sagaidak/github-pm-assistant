package cz.cvut.pmassistant.audit.web;

import java.time.Instant;
import java.util.UUID;

import org.springframework.web.bind.annotation.GetMapping;
import org.springframework.web.bind.annotation.RequestParam;
import org.springframework.web.bind.annotation.RestController;

import cz.cvut.pmassistant.tenant.WorkspaceRef;

/**
 * The audit log of a workspace over HTTP (FR10). Only the owner gets here (see {@code WorkspaceGuard}), and only
 * the events of that workspace; events of the application as a whole are in the server's log, not here.
 */
@RestController
class AuditController {

	private final AuditQueries queries;

	AuditController(AuditQueries queries) {
		this.queries = queries;
	}

	/**
	 * @param issue the number of the issue the events are about
	 * @param from  only events at or after this moment (ISO-8601)
	 * @param to    only events before this moment (ISO-8601)
	 * @param page  counting from zero; a page holds {@value AuditQueries#PAGE_SIZE} events
	 */
	@GetMapping("/api/workspaces/{wid}/audit")
	AuditQueries.AuditPage audit(WorkspaceRef workspace, @RequestParam(required = false) UUID suggestionId,
			@RequestParam(required = false) UUID runId, @RequestParam(required = false) Integer issue,
			@RequestParam(required = false) String type, @RequestParam(required = false) Instant from,
			@RequestParam(required = false) Instant to, @RequestParam(defaultValue = "0") int page) {
		return queries.search(workspace, new AuditQueries.Filter(suggestionId, runId, issue, type, from, to), page);
	}
}
