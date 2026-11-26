package cz.cvut.pmassistant.agent.run;

import java.util.UUID;

import org.springframework.http.HttpStatus;
import org.springframework.web.bind.annotation.GetMapping;
import org.springframework.web.bind.annotation.PathVariable;
import org.springframework.web.bind.annotation.PostMapping;
import org.springframework.web.bind.annotation.RequestBody;
import org.springframework.web.bind.annotation.ResponseStatus;
import org.springframework.web.bind.annotation.RestController;

import cz.cvut.pmassistant.tenant.CurrentUser;
import cz.cvut.pmassistant.tenant.WorkspaceAccessService;
import cz.cvut.pmassistant.tenant.WorkspaceRef;

import jakarta.validation.Valid;
import jakarta.validation.constraints.Positive;

/** Asking for a triage and following it. Only the owner of the workspace may do either. */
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

	private final WorkspaceAccessService access;
	private final AgentRunService runs;
	private final AgentRunQueries queries;

	AgentRunController(WorkspaceAccessService access, AgentRunService runs, AgentRunQueries queries) {
		this.access = access;
		this.runs = runs;
		this.queries = queries;
	}

	@PostMapping("/api/workspaces/{wid}/runs/triage")
	@ResponseStatus(HttpStatus.ACCEPTED)
	Accepted triage(@PathVariable UUID wid, @Valid @RequestBody TriageRequest request, CurrentUser user) {
		WorkspaceRef workspace = access.requireOwned(wid, user);
		AgentRunService.Started started = runs.startTriage(workspace, user, request.repoId(), request.issueNumber());
		return new Accepted(started.runId(), started.alreadyRunning());
	}

	@GetMapping("/api/workspaces/{wid}/runs/{id}")
	RunView run(@PathVariable UUID wid, @PathVariable UUID id, CurrentUser user) {
		WorkspaceRef workspace = access.requireOwned(wid, user);
		return queries.get(workspace, id);
	}
}
