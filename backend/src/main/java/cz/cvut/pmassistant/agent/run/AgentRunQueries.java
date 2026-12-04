package cz.cvut.pmassistant.agent.run;

import java.time.Instant;
import java.util.List;
import java.util.UUID;

import org.springframework.data.domain.PageRequest;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;

import cz.cvut.pmassistant.agent.persistence.AgentRun;
import cz.cvut.pmassistant.agent.persistence.AgentRunRepository;
import cz.cvut.pmassistant.agent.persistence.AgentStep;
import cz.cvut.pmassistant.agent.persistence.AgentStepRepository;
import cz.cvut.pmassistant.agent.persistence.RunStatus;
import cz.cvut.pmassistant.api.ApiException;
import cz.cvut.pmassistant.suggestion.persistence.Suggestion;
import cz.cvut.pmassistant.suggestion.persistence.SuggestionRepository;
import cz.cvut.pmassistant.tenant.WorkspaceRef;

/** Reading runs back. A run is found only through the workspace it belongs to. */
@Service
public class AgentRunQueries {

	/** How many runs the list holds. */
	public static final int RECENT = 30;

	/** A run in the list: where it stands and what it cost, without its steps. */
	public record Summary(UUID id, String agent, String status, Long repoId, Integer issueNumber, Instant startedAt,
			Instant finishedAt, int inputTokens, int outputTokens, String failureReason) {
	}

	private final AgentRunRepository runs;
	private final AgentStepRepository steps;
	private final SuggestionRepository suggestions;

	AgentRunQueries(AgentRunRepository runs, AgentStepRepository steps, SuggestionRepository suggestions) {
		this.runs = runs;
		this.steps = steps;
		this.suggestions = suggestions;
	}

	/** The latest {@value #RECENT} runs of the workspace, newest first. */
	@Transactional(readOnly = true)
	public List<Summary> recent(WorkspaceRef workspace) {
		return runs.findByWorkspaceIdOrderByStartedAtDesc(workspace.workspaceId(), PageRequest.of(0, RECENT)).stream()
				.map(run -> new Summary(run.getId(), run.getAgent(), run.getStatus().name(), run.getGithubRepoId(),
						run.getIssueNumber(), run.getStartedAt(), run.getFinishedAt(), run.getInputTokens(),
						run.getOutputTokens(), run.getFailureReason() == null ? null : run.getFailureReason().name()))
				.toList();
	}

	/**
	 * @throws ApiException 404 if there is no such run in this workspace; a run of another workspace looks the same
	 */
	@Transactional(readOnly = true)
	public RunView get(WorkspaceRef workspace, UUID runId) {
		AgentRun run = runs.findByIdAndWorkspaceId(runId, workspace.workspaceId())
				.orElseThrow(() -> ApiException.notFound("Run " + runId + " not found in this workspace"));
		List<RunView.StepView> trace = steps.findStepsOfRun(runId, workspace.workspaceId()).stream()
				.map(AgentRunQueries::view).toList();
		RunView.Failure failure = run.getStatus() == RunStatus.FAILED
				? new RunView.Failure(run.getFailureReason().name(), run.getFailureDetail()) : null;
		UUID suggestionId = suggestions.findByRunIdAndWorkspaceId(runId, workspace.workspaceId()).map(Suggestion::getId)
				.orElse(null);
		return new RunView(run.getId(), run.getAgent(), run.getStatus().name(), run.getGithubRepoId(),
				run.getIssueNumber(), run.getModel(), run.getStartedAt(), run.getFinishedAt(), run.getSteps(),
				run.getInputTokens(), run.getOutputTokens(), run.getCacheReadTokens(), run.getRepeatedCalls(),
				run.getFinalOutput(), failure, suggestionId, trace);
	}

	private static RunView.StepView view(AgentStep step) {
		return new RunView.StepView(step.getSeq(), step.getType().name(), step.getToolName(), step.getArgs(),
				step.getOutput(), step.isError(), step.getInputTokens(), step.getOutputTokens(), step.getDurationMs());
	}
}
