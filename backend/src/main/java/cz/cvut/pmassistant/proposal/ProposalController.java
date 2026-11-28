package cz.cvut.pmassistant.proposal;

import java.util.UUID;

import org.springframework.web.bind.annotation.GetMapping;
import org.springframework.web.bind.annotation.PathVariable;
import org.springframework.web.bind.annotation.RequestParam;
import org.springframework.web.bind.annotation.RestController;

import cz.cvut.pmassistant.tenant.WorkspaceRef;

/**
 * Proposals of a workspace over HTTP: what the agents ask to change, and what became of it. Only the owner of the
 * workspace gets here (see {@code WorkspaceGuard}).
 */
@RestController
class ProposalController {

	private final ProposalQueries queries;

	ProposalController(ProposalQueries queries) {
		this.queries = queries;
	}

	/**
	 * @param status only proposals in this status, for example the {@code PENDING} ones that wait for a decision
	 * @param page   counting from zero; a page holds {@value ProposalQueries#PAGE_SIZE} proposals
	 */
	@GetMapping("/api/workspaces/{wid}/proposals")
	ProposalQueries.Page list(WorkspaceRef workspace, @RequestParam(required = false) ProposalStatus status,
			@RequestParam(defaultValue = "0") int page) {
		return queries.list(workspace, status, page);
	}

	@GetMapping("/api/workspaces/{wid}/proposals/{id}")
	ProposalQueries.Detail get(WorkspaceRef workspace, @PathVariable UUID id) {
		return queries.get(workspace, id);
	}
}
