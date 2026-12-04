package cz.cvut.pmassistant.agent.run;

import java.util.List;
import java.util.UUID;

import org.springframework.http.HttpStatus;
import org.springframework.web.bind.annotation.GetMapping;
import org.springframework.web.bind.annotation.PathVariable;
import org.springframework.web.bind.annotation.PostMapping;
import org.springframework.web.bind.annotation.RequestBody;
import org.springframework.web.bind.annotation.ResponseStatus;
import org.springframework.web.bind.annotation.RestController;

import cz.cvut.pmassistant.tenant.CurrentUser;
import cz.cvut.pmassistant.tenant.WorkspaceRef;

import jakarta.validation.Valid;
import jakarta.validation.constraints.Positive;

/**
 * Running agents in a workspace: asking for a triage and following it, and the "suggest roles" button of a
 * repository. Only the owner of the workspace gets here (see {@code WorkspaceGuard}).
 */
@RestController
class AgentRunController {

	/**
	 * The body of {@code POST /api/workspaces/{wid}/runs/triage}.
	 *
	 * @param repoId the numeric GitHub id of a repository of the workspace, as the workspace shows it
	 */
	record TriageRequest(@Positive long repoId, @Positive int issueNumber) {
	}

	/** The answer: where to look for the run, and whether it was already running for this issue. */
	record Accepted(UUID runId, boolean alreadyRunning) {
	}

	private final AgentRunService runs;
	private final AgentRunQueries queries;
	private final SuggestRolesService suggestions;

	AgentRunController(AgentRunService runs, AgentRunQueries queries, SuggestRolesService suggestions) {
		this.runs = runs;
		this.queries = queries;
		this.suggestions = suggestions;
	}

	@PostMapping("/api/workspaces/{wid}/runs/triage")
	@ResponseStatus(HttpStatus.ACCEPTED)
	Accepted triage(WorkspaceRef workspace, @Valid @RequestBody TriageRequest request, CurrentUser user) {
		AgentRunService.Started started = runs.startTriage(workspace, user, request.repoId(), request.issueNumber());
		return new Accepted(started.runId(), started.alreadyRunning());
	}

	@GetMapping("/api/workspaces/{wid}/runs")
	List<AgentRunQueries.Summary> recent(WorkspaceRef workspace) {
		return queries.recent(workspace);
	}

	@GetMapping("/api/workspaces/{wid}/runs/{id}")
	RunView run(WorkspaceRef workspace, @PathVariable UUID id) {
		return queries.get(workspace, id);
	}

	@PostMapping("/api/workspaces/{wid}/repositories/{rid}/labels/suggest-roles")
	SuggestRolesService.Result suggestRoles(WorkspaceRef workspace, @PathVariable UUID rid, CurrentUser user) {
		return suggestions.suggest(workspace, user, rid);
	}
}
