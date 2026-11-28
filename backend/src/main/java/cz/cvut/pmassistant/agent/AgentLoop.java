package cz.cvut.pmassistant.agent;

import java.time.Duration;
import java.time.Instant;
import java.util.ArrayList;
import java.util.HashMap;
import java.util.List;
import java.util.Map;
import java.util.Optional;
import java.util.concurrent.ExecutionException;
import java.util.concurrent.ExecutorService;
import java.util.concurrent.Executors;
import java.util.concurrent.Future;
import java.util.concurrent.TimeUnit;
import java.util.concurrent.TimeoutException;

import cz.cvut.pmassistant.llm.LlmClient;
import cz.cvut.pmassistant.llm.LlmUnavailableException;
import cz.cvut.pmassistant.llm.model.ContentPart;
import cz.cvut.pmassistant.llm.model.LlmMessage;
import cz.cvut.pmassistant.llm.model.LlmRequest;
import cz.cvut.pmassistant.llm.model.LlmResponse;
import cz.cvut.pmassistant.llm.model.StopReason;
import cz.cvut.pmassistant.llm.model.ToolSpec;
import cz.cvut.pmassistant.llm.model.Usage;

import tools.jackson.databind.JsonNode;

/**
 * The ReAct loop: ask the model, run the tools it asks for, give it the results, repeat until it calls the
 * agent's terminal tool. Our own loop (not a framework) so every limit is enforced and every step recorded.
 * <p>
 * The terminal tool is the agent's only way to act: everything else it can call is a read. A run that does not
 * end with a valid terminal call is a failure and produces nothing.
 */
public class AgentLoop {

	/** The same tool with the same arguments may be answered twice; the third time is refused. */
	private static final int MAX_IDENTICAL_CALLS = 2;

	/**
	 * A call as far as repeats are concerned. JSON objects are equal whatever the order of their keys, so the same
	 * arguments written in another order are still the same call.
	 */
	private record CallKey(String tool, JsonNode arguments) {
	}

	private final LlmClient llm;
	private final AgentRunRecorder recorder;
	/** Tools run on virtual threads so that a stuck one can be abandoned after its timeout. */
	private final ExecutorService toolExecutor = Executors.newVirtualThreadPerTaskExecutor();

	public AgentLoop(LlmClient llm, AgentRunRecorder recorder) {
		this.llm = llm;
		this.recorder = recorder;
	}

	/**
	 * Runs the agent to the end. Expected problems (limits, refusal, unavailable model) come back as
	 * {@link AgentRunResult.Failed}; an unexpected exception is recorded as a failed run and rethrown.
	 */
	public AgentRunResult run(AgentRunRequest request, RunContext context) {
		return new Execution(request, context).execute();
	}

	/** The state of one run. */
	private final class Execution {

		private final AgentRunRequest request;
		private final AgentDefinition agent;
		private final RunContext context;
		private final RunLimits limits;
		private final ToolRegistry registry;
		private final List<ToolSpec> specs;
		private final List<LlmMessage> messages = new ArrayList<>();
		private Usage usage = Usage.ZERO;
		private int seq;
		private int llmSteps;
		private int reminders;
		private int invalidFinalAnswers;
		private int repeatedCalls;
		private final Map<CallKey, Integer> callCounts = new HashMap<>();
		private final Instant startedAt;
		private final ArgumentValidator finalAnswerValidator;
		private final Map<String, ArgumentValidator> toolArgumentValidators = new HashMap<>();

		Execution(AgentRunRequest request, RunContext context) {
			this.request = request;
			this.agent = request.agent();
			this.context = context;
			this.limits = agent.limits();
			this.registry = agent.registry();
			this.specs = agent.allSpecs();
			this.startedAt = context.clock().instant();
			this.finalAnswerValidator = new ArgumentValidator(agent.terminalTool().inputSchema());
			for (ToolSpec spec : registry.specs()) {
				toolArgumentValidators.put(spec.name(), new ArgumentValidator(spec.inputSchema()));
			}
		}

		AgentRunResult execute() {
			recorder.started(new AgentRunRecorder.RunStart(context.runId(), context.workspace().workspaceId(),
					request.githubRepoId(), request.triggeredBy(), agent.name(), request.trigger(), request.input(),
					llm.model(), now()));
			AgentRunResult result;
			try {
				messages.add(LlmMessage.user(request.userMessage()));
				result = loop();
			}
			catch (RuntimeException unexpected) {
				finish(new AgentRunResult.Failed(FailureReason.INTERNAL_ERROR, String.valueOf(unexpected)));
				throw unexpected;
			}
			finish(result);
			return result;
		}

		private AgentRunResult loop() {
			for (int step = 1; step <= limits.maxSteps(); step++) {
				Duration elapsed = Duration.between(startedAt, now());
				if (elapsed.compareTo(limits.maxDuration()) > 0) {
					return fail(FailureReason.TIME_LIMIT, "The run took " + elapsed.toSeconds()
							+ " s, the limit is " + limits.maxDuration().toSeconds() + " s");
				}
				Instant callStarted = now();
				LlmResponse response;
				try {
					response = llm.chat(new LlmRequest(agent.systemPrompt(), messages, specs, limits.maxOutputTokens()));
				}
				catch (LlmUnavailableException e) {
					return fail(FailureReason.LLM_UNAVAILABLE, e.reason() + ": " + e.getMessage());
				}
				llmSteps++;
				usage = usage.plus(response.usage());
				recorder.llmStep(context.runId(), new AgentRunRecorder.LlmStep(++seq, response.usage(),
						Duration.between(callStarted, now()), response.text()));
				messages.add(assistantMessage(response));

				// Checked before anything the response asks for is done: a run over budget stops here.
				if (usage.totalTokens() > limits.maxTotalTokens()) {
					return fail(FailureReason.TOKEN_LIMIT, "The run used " + usage.totalTokens()
							+ " tokens, the limit is " + limits.maxTotalTokens());
				}
				if (response.stopReason() == StopReason.REFUSAL) {
					return fail(FailureReason.REFUSAL, "The model declined to answer");
				}
				if (response.stopReason() == StopReason.MAX_TOKENS) {
					return fail(FailureReason.MAX_TOKENS, "The answer was cut off at " + limits.maxOutputTokens()
							+ " tokens");
				}

				List<ContentPart.ToolCall> calls = response.toolCalls();
				if (calls.isEmpty()) {
					Optional<AgentRunResult> failure = remindAboutFinalAnswer();
					if (failure.isPresent()) {
						return failure.get();
					}
					continue;
				}
				Optional<AgentRunResult> ended = handleToolCalls(calls);
				if (ended.isPresent()) {
					return ended.get();
				}
			}
			return fail(FailureReason.STEP_LIMIT, "No final answer after " + limits.maxSteps() + " steps");
		}

		/** The model stopped without calling anything: one reminder, then the run fails. */
		private Optional<AgentRunResult> remindAboutFinalAnswer() {
			if (reminders >= 1) {
				return Optional.of(fail(FailureReason.NO_FINAL_ANSWER,
						"The model ended its turn twice without calling " + agent.terminalTool().name()));
			}
			reminders++;
			messages.add(LlmMessage.user("You have not submitted your result yet. Finish by calling the tool "
					+ agent.terminalTool().name() + "."));
			return Optional.empty();
		}

		/**
		 * Runs the calls of one assistant turn in order and answers all of them in ONE message. Returns a
		 * result if the run ends here (the terminal tool was called).
		 */
		private Optional<AgentRunResult> handleToolCalls(List<ContentPart.ToolCall> calls) {
			List<ContentPart.ToolResult> results = new ArrayList<>();
			for (ContentPart.ToolCall call : calls) {
				if (call.name().equals(agent.terminalTool().name())) {
					Optional<AgentRunResult> ended = handleFinalAnswer(call, results);
					if (ended.isPresent()) {
						return ended;
					}
					continue;
				}
				results.add(runReadTool(call));
			}
			messages.add(LlmMessage.toolResults(results));
			return Optional.empty();
		}

		/**
		 * The terminal call ends the run if its arguments match the schema and the agent's own check accepts them.
		 * If not, the model is told what is wrong and gets one more chance (the two lines of the NFR7 defence); a
		 * second answer that is not acceptable, whichever line stops it, fails the run.
		 */
		private Optional<AgentRunResult> handleFinalAnswer(ContentPart.ToolCall call,
				List<ContentPart.ToolResult> results) {
			List<String> problems = finalAnswerValidator.validate(call.arguments());
			String complaint = "The arguments of " + call.name() + " do not match its schema: ";
			if (problems.isEmpty()) {
				problems = agent.finalAnswerCheck().problems(call.arguments(), context);
				if (problems.isEmpty()) {
					return Optional.of(new AgentRunResult.Completed(call.arguments()));
				}
				complaint = "The answer given to " + call.name() + " is not acceptable: ";
			}
			invalidFinalAnswers++;
			String description = String.join("; ", problems);
			String message = complaint + description + ". Call the tool again with corrected arguments.";
			recorder.invalidFinalAnswer(context.runId(), call.arguments(), description);
			recorder.toolStep(context.runId(), new AgentRunRecorder.ToolStep(++seq, call.name(), call.arguments(),
					message, true, Duration.ZERO));
			if (invalidFinalAnswers >= 2) {
				return Optional.of(fail(FailureReason.INVALID_FINAL_ANSWER,
						"The final answer was invalid twice: " + description));
			}
			results.add(new ContentPart.ToolResult(call.id(), message, true));
			return Optional.empty();
		}

		private ContentPart.ToolResult runReadTool(ContentPart.ToolCall call) {
			Instant toolStarted = now();
			ToolOutcome outcome;
			Optional<Tool> tool = registry.find(call.name());
			List<String> problems = tool.isPresent()
					? toolArgumentValidators.get(call.name()).validate(call.arguments()) : List.of();
			if (tool.isEmpty()) {
				outcome = ToolOutcome.error("Unknown tool: " + call.name() + ". Available tools: "
						+ String.join(", ", registry.specs().stream().map(ToolSpec::name).toList())
						+ ", " + agent.terminalTool().name());
			}
			else if (!problems.isEmpty()) {
				// Models, small local ones above all, often send arguments that do not fit: say what is wrong.
				outcome = ToolOutcome.error("The arguments of " + call.name() + " do not match its schema: "
						+ String.join("; ", problems) + ". Call the tool again with corrected arguments.");
			}
			else if (isRepeat(call)) {
				repeatedCalls++;
				outcome = ToolOutcome.error("You already called " + call.name() + " with these arguments and got "
						+ "the result. Use that earlier result instead of asking again.");
			}
			else {
				outcome = execute(tool.get(), call.arguments());
			}
			recorder.toolStep(context.runId(), new AgentRunRecorder.ToolStep(++seq, call.name(), call.arguments(),
					outcome.content(), outcome.isError(), Duration.between(toolStarted, now())));
			return new ContentPart.ToolResult(call.id(), outcome.content(), outcome.isError());
		}

		/**
		 * A model that calls the same tool with the same arguments again and again is going in circles (a known
		 * failure of the ReAct pattern). The call is counted and, from the third time, refused.
		 */
		private boolean isRepeat(ContentPart.ToolCall call) {
			int times = callCounts.merge(new CallKey(call.name(), call.arguments()), 1, Integer::sum);
			return times > MAX_IDENTICAL_CALLS;
		}

		/**
		 * Runs a tool with a time limit. A tool that fails, throws or hangs does not fail the run: the model is
		 * told, and may do without it. A tool that ignores the interrupt keeps running in the background, but
		 * nothing waits for it.
		 */
		private ToolOutcome execute(Tool tool, JsonNode arguments) {
			Future<ToolOutcome> future = toolExecutor.submit(() -> tool.execute(arguments, context));
			try {
				ToolOutcome outcome = future.get(limits.toolTimeout().toMillis(), TimeUnit.MILLISECONDS);
				return outcome != null ? outcome : ToolOutcome.error("Tool " + tool.name() + " returned nothing");
			}
			catch (TimeoutException e) {
				future.cancel(true);
				return ToolOutcome.error("Tool " + tool.name() + " timed out after "
						+ limits.toolTimeout().toMillis() + " ms");
			}
			catch (ExecutionException e) {
				if (e.getCause() instanceof Error error) {
					throw error;
				}
				Throwable cause = e.getCause();
				return ToolOutcome.error("Tool " + tool.name() + " failed: " + cause.getClass().getSimpleName() + ": "
						+ cause.getMessage());
			}
			catch (InterruptedException e) {
				future.cancel(true);
				Thread.currentThread().interrupt();
				throw new IllegalStateException("Interrupted while waiting for tool " + tool.name(), e);
			}
		}

		/** Providers reject empty messages, so a response with no content gets a placeholder. */
		private LlmMessage assistantMessage(LlmResponse response) {
			if (response.parts().isEmpty()) {
				return LlmMessage.assistant(List.of(new ContentPart.Text("(no content)")));
			}
			return LlmMessage.assistant(response.parts());
		}

		private AgentRunResult fail(FailureReason reason, String detail) {
			return new AgentRunResult.Failed(reason, detail);
		}

		private void finish(AgentRunResult result) {
			recorder.finished(context.runId(), new AgentRunRecorder.RunFinish(context.workspace().workspaceId(), now(),
					result, llmSteps, usage, repeatedCalls));
		}

		private Instant now() {
			return context.clock().instant();
		}
	}
}
