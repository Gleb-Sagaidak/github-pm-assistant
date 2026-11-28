package cz.cvut.pmassistant.agent.persistence;

import java.time.Clock;
import java.time.Duration;
import java.util.LinkedHashMap;
import java.util.Map;
import java.util.Optional;
import java.util.UUID;

import org.springframework.stereotype.Component;
import org.springframework.transaction.annotation.Propagation;
import org.springframework.transaction.annotation.Transactional;

import cz.cvut.pmassistant.agent.AgentRunRecorder;
import cz.cvut.pmassistant.agent.AgentRunResult;
import cz.cvut.pmassistant.agent.FailureReason;
import cz.cvut.pmassistant.audit.AuditEvent;
import cz.cvut.pmassistant.audit.AuditEventType;
import cz.cvut.pmassistant.audit.AuditLog;

import tools.jackson.databind.JsonNode;
import tools.jackson.databind.json.JsonMapper;

/**
 * Stores what the agent loop reports in the database. Every call commits on its own, whatever transaction the
 * caller is in: a step is on record even if the caller later rolls back, so the trail of a run is never lost
 * with it (NFR10).
 * <p>
 * The audit events of a run (FR10) are written in the same transaction as the state they describe, so a run
 * never changes without its event and an event never describes a change that did not happen.
 */
@Component
public class JpaAgentRunRecorder implements AgentRunRecorder {

	/** What an audit event keeps of a long text; the whole of it stays with the steps of the run. */
	static final int SUMMARY_LENGTH = 500;

	private static final JsonMapper JSON = JsonMapper.shared();

	private final AgentRunRepository runs;
	private final AgentStepRepository steps;
	private final AuditLog audit;
	private final Clock clock;

	public JpaAgentRunRecorder(AgentRunRepository runs, AgentStepRepository steps, AuditLog audit, Clock clock) {
		this.runs = runs;
		this.steps = steps;
		this.audit = audit;
		this.clock = clock;
	}

	@Override
	@Transactional(propagation = Propagation.REQUIRES_NEW)
	public void started(RunStart start) {
		// A run the API has queued already has its row: the loop only moves it from queued to running.
		Optional<AgentRun> queued = runs.findByIdAndWorkspaceId(start.runId(), start.workspaceId())
				.filter(run -> run.getStatus() == RunStatus.QUEUED);
		AgentRun run;
		if (queued.isPresent()) {
			run = queued.get();
			run.markRunning(start);
		}
		else {
			run = AgentRun.started(start);
		}
		runs.save(run);
		Map<String, Object> payload = payload();
		payload.put("trigger", start.trigger());
		payload.put("model", start.model());
		record(AuditEventType.RUN_STARTED, run.getWorkspaceId(), start.agent(), start.runId(), issueOf(run), payload);
	}

	@Override
	@Transactional(propagation = Propagation.REQUIRES_NEW)
	public void llmStep(UUID runId, LlmStep step) {
		steps.save(AgentStep.llm(runId, step, clock.instant()));
	}

	@Override
	@Transactional(propagation = Propagation.REQUIRES_NEW)
	public void toolStep(UUID runId, ToolStep step) {
		steps.save(AgentStep.tool(runId, step, clock.instant()));
		Map<String, Object> payload = payload();
		payload.put("seq", step.seq());
		payload.put("tool", step.toolName());
		payload.put("arguments", plain(step.arguments()));
		payload.put("result", summary(step.output()));
		payload.put("isError", step.isError());
		recordFor(runId, AuditEventType.TOOL_CALLED, payload);
	}

	@Override
	@Transactional(propagation = Propagation.REQUIRES_NEW)
	public void invalidFinalAnswer(UUID runId, JsonNode arguments, String problems) {
		Map<String, Object> payload = payload();
		payload.put("problems", problems);
		payload.put("output", plain(arguments));
		recordFor(runId, AuditEventType.OUTPUT_INVALID, payload);
	}

	@Override
	@Transactional(propagation = Propagation.REQUIRES_NEW)
	public void finished(UUID runId, RunFinish finish) {
		AgentRun run = runs.findByIdAndWorkspaceId(runId, finish.workspaceId())
				.orElseThrow(() -> new IllegalStateException("Run " + runId + " was not started"));
		run.finish(finish);
		runs.save(run);

		Map<String, Object> payload = payload();
		payload.put("steps", finish.llmSteps());
		payload.put("inputTokens", finish.usage().inputTokens());
		payload.put("outputTokens", finish.usage().outputTokens());
		payload.put("repeatedCalls", finish.repeatedCalls());
		payload.put("durationMs", Duration.between(run.getStartedAt(), finish.finishedAt()).toMillis());
		if (finish.result() instanceof AgentRunResult.Failed failed) {
			payload.put("reason", failed.reason().name());
			payload.put("detail", summary(failed.detail()));
			record(AuditEventType.RUN_FAILED, run.getWorkspaceId(), run.getAgent(), runId, run.getIssueNumber(), payload);
			if (failed.reason() == FailureReason.LLM_UNAVAILABLE) {
				Map<String, Object> error = payload();
				error.put("service", "llm");
				error.put("detail", summary(failed.detail()));
				record(AuditEventType.EXTERNAL_API_ERROR, run.getWorkspaceId(), run.getAgent(), runId,
						run.getIssueNumber(), error);
			}
		}
		else {
			record(AuditEventType.RUN_COMPLETED, run.getWorkspaceId(), run.getAgent(), runId, run.getIssueNumber(),
					payload);
		}
	}

	/** An event of a run that is already going on; its workspace and issue are looked up from the run. */
	private void recordFor(UUID runId, AuditEventType type, Map<String, Object> payload) {
		AgentRunRepository.RunOwner owner = runs.findOwnerById(runId)
				.orElseThrow(() -> new IllegalStateException("Run " + runId + " was not started"));
		record(type, owner.getWorkspaceId(), owner.getAgent(), runId, owner.getIssueNumber(), payload);
	}

	private void record(AuditEventType type, UUID workspaceId, String agent, UUID runId, Integer issueNumber,
			Map<String, Object> payload) {
		audit.record(new AuditEvent(workspaceId, type, agent, runId, null, issueNumber, payload));
	}

	/** The issue a run is about: a queued run knows it, a run that started without the queue has it in its input. */
	private static Integer issueOf(AgentRun run) {
		if (run.getIssueNumber() != null) {
			return run.getIssueNumber();
		}
		JsonNode number = run.getInput() == null ? null : run.getInput().get("issueNumber");
		return number != null && number.isInt() ? number.intValue() : null;
	}

	private static Map<String, Object> payload() {
		return new LinkedHashMap<>();
	}

	/** Arguments and answers as plain maps and lists, which the JSON column of an audit event stores as they are. */
	private static Object plain(JsonNode node) {
		return node == null ? null : JSON.treeToValue(node, Object.class);
	}

	static String summary(String text) {
		if (text == null || text.length() <= SUMMARY_LENGTH) {
			return text;
		}
		return text.substring(0, SUMMARY_LENGTH) + "...";
	}
}
