package cz.cvut.pmassistant.agent.run;

import java.time.Instant;
import java.util.List;
import java.util.UUID;

import tools.jackson.databind.JsonNode;

/**
 * A run as the API shows it to the owner of its workspace: where it stands, what it cost, what it did step by
 * step, and its result or the reason it failed.
 *
 * @param status      QUEUED, RUNNING, COMPLETED or FAILED
 * @param result      the final answer of a completed run; null otherwise
 * @param failure     why a failed run failed (the reason and the detail); null otherwise
 * @param modelCalls  how many times the model was called
 * @param suggestionId  the suggestion this run made, once it exists; null while it is still going, if it failed, or if
 *                    there was nothing to suggest
 */
public record RunView(UUID id, String agent, String status, Long repoId, Integer issueNumber, String model,
		Instant startedAt, Instant finishedAt, int modelCalls, int inputTokens, int outputTokens, int cacheReadTokens,
		int repeatedCalls, JsonNode result, Failure failure, UUID suggestionId, List<StepView> steps) {

	public record Failure(String reason, String detail) {
	}

	/** One call to the model or to a tool; {@code tool}, {@code arguments} and {@code output} are set for tool calls. */
	public record StepView(int seq, String type, String tool, JsonNode arguments, JsonNode output, boolean error,
			Integer inputTokens, Integer outputTokens, int durationMs) {
	}
}
