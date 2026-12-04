package cz.cvut.pmassistant.suggestion;

import java.util.UUID;

import org.springframework.http.HttpStatus;
import org.springframework.web.bind.annotation.GetMapping;
import org.springframework.web.bind.annotation.PathVariable;
import org.springframework.web.bind.annotation.PostMapping;
import org.springframework.web.bind.annotation.RequestBody;
import org.springframework.web.bind.annotation.RequestParam;
import org.springframework.web.bind.annotation.ResponseStatus;
import org.springframework.web.bind.annotation.RestController;

import cz.cvut.pmassistant.tenant.CurrentUser;
import cz.cvut.pmassistant.tenant.WorkspaceRef;

import jakarta.validation.Valid;
import jakarta.validation.constraints.Size;

/**
 * Suggestions of a workspace over HTTP: what the agents ask to change, what became of it, and the decision on it.
 * Only the owner of the workspace gets here (see {@code WorkspaceGuard}); a decision also needs the right role on
 * the repository in GitHub (see {@link SuggestionDecisionService}).
 */
@RestController
class SuggestionController {

	/** The optional body of a decision: why. */
	record DecisionRequest(@Size(max = 2000) String comment) {
	}

	/** The answer to a decision: the suggestion and the status it has now. */
	record Decided(UUID id, String status) {
	}

	private final SuggestionQueries queries;
	private final SuggestionDecisionService decisions;

	SuggestionController(SuggestionQueries queries, SuggestionDecisionService decisions) {
		this.queries = queries;
		this.decisions = decisions;
	}

	/**
	 * @param status only suggestions in this status, for example the {@code PENDING} ones that wait for a decision
	 * @param page   counting from zero; a page holds {@value SuggestionQueries#PAGE_SIZE} suggestions
	 */
	@GetMapping("/api/workspaces/{wid}/suggestions")
	SuggestionQueries.Page list(WorkspaceRef workspace, @RequestParam(required = false) SuggestionStatus status,
			@RequestParam(defaultValue = "0") int page) {
		return queries.list(workspace, status, page);
	}

	@GetMapping("/api/workspaces/{wid}/suggestions/{id}")
	SuggestionQueries.Detail get(WorkspaceRef workspace, @PathVariable UUID id) {
		return queries.get(workspace, id);
	}

	/** Accepted, not done: the changes in GitHub are made in the background once the approval is stored. */
	@PostMapping("/api/workspaces/{wid}/suggestions/{id}/approve")
	@ResponseStatus(HttpStatus.ACCEPTED)
	Decided approve(WorkspaceRef workspace, CurrentUser user, @PathVariable UUID id,
			@Valid @RequestBody(required = false) DecisionRequest body) {
		decisions.approve(workspace, user, id, comment(body));
		return new Decided(id, SuggestionStatus.APPROVED.name());
	}

	@PostMapping("/api/workspaces/{wid}/suggestions/{id}/reject")
	Decided reject(WorkspaceRef workspace, CurrentUser user, @PathVariable UUID id,
			@Valid @RequestBody(required = false) DecisionRequest body) {
		decisions.reject(workspace, user, id, comment(body));
		return new Decided(id, SuggestionStatus.REJECTED.name());
	}

	private static String comment(DecisionRequest body) {
		return body == null ? null : body.comment();
	}
}
