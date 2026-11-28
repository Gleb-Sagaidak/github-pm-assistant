package cz.cvut.pmassistant.agent;

import java.time.Duration;
import java.time.Instant;
import java.util.UUID;

import cz.cvut.pmassistant.llm.model.Usage;

import tools.jackson.databind.JsonNode;

/**
 * Where the loop writes down what happens (FR7, NFR10): the start of a run, every model call and tool call, and
 * the end. The loop does not know how it is stored; the database implementation arrives with the persistence
 * layer, tests use an in-memory one.
 * <p>
 * Steps are numbered in one sequence per run, model calls and tool calls together.
 */
public interface AgentRunRecorder {

	void started(RunStart start);

	void llmStep(UUID runId, LlmStep step);

	void toolStep(UUID runId, ToolStep step);

	void finished(UUID runId, RunFinish finish);

	/**
	 * The model's final answer was rejected, by the schema or by the domain check of the agent. The loop reports it
	 * apart from the step, which is only an error result for the model; a recorder that keeps an audit trail
	 * writes down what was wrong and what the model had sent.
	 *
	 * @param problems what was wrong, as the model was told
	 */
	default void invalidFinalAnswer(UUID runId, JsonNode arguments, String problems) {
	}

	/**
	 * @param githubRepoId the repository the run is about, or null for a run over the whole workspace
	 * @param triggeredBy  the user who started it, or null for a webhook or schedule
	 * @param input        what the run was asked to do, as structured data; may be null
	 */
	record RunStart(UUID runId, UUID workspaceId, Long githubRepoId, UUID triggeredBy, String agent, String trigger,
			JsonNode input, String model, Instant startedAt) {
	}

	/** One model call; {@code text} is what the model wrote besides tool calls. */
	record LlmStep(int seq, Usage usage, Duration duration, String text) {
	}

	record ToolStep(int seq, String toolName, JsonNode arguments, String output, boolean isError,
			Duration duration) {
	}

	/**
	 * @param workspaceId   the workspace of the run, so storage can find the run under the workspace rule
	 * @param llmSteps      how many times the model was called
	 * @param usage         tokens over the whole run
	 * @param repeatedCalls how many tool calls were refused as repeats (a metric of the "going in circles" failure)
	 */
	record RunFinish(UUID workspaceId, Instant finishedAt, AgentRunResult result, int llmSteps, Usage usage,
			int repeatedCalls) {

		/** The end of a run whose loop never started, for example because no worker could take it. */
		public static RunFinish failedBeforeStart(UUID workspaceId, Instant finishedAt, String detail) {
			return new RunFinish(workspaceId, finishedAt, new AgentRunResult.Failed(FailureReason.INTERNAL_ERROR, detail),
					0, Usage.ZERO, 0);
		}
	}
}
