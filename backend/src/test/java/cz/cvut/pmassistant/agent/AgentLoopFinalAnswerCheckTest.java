package cz.cvut.pmassistant.agent;

import static cz.cvut.pmassistant.agent.AgentTestSupport.TERMINAL;
import static cz.cvut.pmassistant.agent.AgentTestSupport.context;
import static cz.cvut.pmassistant.agent.AgentTestSupport.json;
import static cz.cvut.pmassistant.agent.AgentTestSupport.terminal;
import static cz.cvut.pmassistant.agent.AgentTestSupport.usage;
import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;

import java.util.ArrayList;
import java.util.List;

import org.junit.jupiter.api.Test;

import cz.cvut.pmassistant.llm.fake.ScriptedLlmClient;
import cz.cvut.pmassistant.llm.model.ContentPart;
import cz.cvut.pmassistant.llm.model.LlmResponse;
import cz.cvut.pmassistant.llm.model.ToolSpec;

import tools.jackson.databind.JsonNode;

/** The agent's own check of the final answer works like the schema: one correction, then the run fails. */
class AgentLoopFinalAnswerCheckTest {

	private static final String SCHEMA = """
			{"type":"object","properties":{"label":{"type":"string"}},"required":["label"],
			 "additionalProperties":false}""";

	private final RecordingRunRecorder recorder = new RecordingRunRecorder();
	private final ToolSpec terminal = terminal(SCHEMA);
	private final List<JsonNode> checked = new ArrayList<>();

	/** Accepts only the label "bug". */
	private final FinalAnswerCheck onlyBug = (arguments, context) -> {
		checked.add(arguments);
		return arguments.get("label").asString().equals("bug") ? List.of()
				: List.of("label '" + arguments.get("label").asString() + "' does not exist");
	};

	private AgentRunResult run(FinalAnswerCheck check, ScriptedLlmClient llm) {
		AgentDefinition agent = new AgentDefinition("test-agent", "You are a test agent.", List.of(), terminal,
				RunLimits.standard(), check);
		return new AgentLoop(llm, recorder).run(AgentRunRequest.manual(agent, "go"), context());
	}

	private static LlmResponse submit(String id, String label) {
		return LlmResponse.ofToolCall(id, TERMINAL, json("{\"label\":\"" + label + "\"}"), usage(1, 1));
	}

	@Test
	void anAnswerTheCheckAcceptsCompletesTheRun() {
		AgentRunResult result = run(onlyBug, ScriptedLlmClient.of(submit("a", "bug")));

		assertThat(result).isEqualTo(new AgentRunResult.Completed(json("{\"label\":\"bug\"}")));
		assertThat(checked).hasSize(1);
	}

	@Test
	void anAnswerTheCheckRefusesIsReturnedToTheModelWithTheReasons() {
		ScriptedLlmClient llm = ScriptedLlmClient.of(submit("a", "defect"), submit("b", "bug"));

		AgentRunResult result = run(onlyBug, llm);

		assertThat(result).isEqualTo(new AgentRunResult.Completed(json("{\"label\":\"bug\"}")));
		ContentPart.ToolResult complaint = (ContentPart.ToolResult) llm.requests().get(1).messages().get(2).parts().get(0);
		assertThat(complaint.toolCallId()).isEqualTo("a");
		assertThat(complaint.isError()).isTrue();
		assertThat(complaint.content()).contains(TERMINAL, "not acceptable", "label 'defect' does not exist",
				"corrected");
		assertThat(recorder.toolSteps).singleElement().satisfies(step -> assertThat(step.isError()).isTrue());
	}

	@Test
	void anAnswerTheCheckRefusesTwiceFailsTheRunWithTheReasons() {
		ScriptedLlmClient llm = ScriptedLlmClient.of(submit("a", "defect"), submit("b", "issue"));

		AgentRunResult result = run(onlyBug, llm);

		assertThat(result).isInstanceOfSatisfying(AgentRunResult.Failed.class, failed -> {
			assertThat(failed.reason()).isEqualTo(FailureReason.INVALID_FINAL_ANSWER);
			assertThat(failed.detail()).contains("twice", "label 'issue' does not exist");
		});
		assertThat(llm.callCount()).isEqualTo(2);
	}

	@Test
	void theCheckSeesOnlyAnswersThatPassedTheSchemaAndTheTwoChancesAreShared() {
		ScriptedLlmClient llm = ScriptedLlmClient.of(
				LlmResponse.ofToolCall("a", TERMINAL, json("{\"label\":5}"), usage(1, 1)), submit("b", "defect"));

		AgentRunResult result = run(onlyBug, llm);

		assertThat(result).isInstanceOfSatisfying(AgentRunResult.Failed.class,
				failed -> assertThat(failed.reason()).isEqualTo(FailureReason.INVALID_FINAL_ANSWER));
		assertThat(checked).as("the first answer never reached the check").hasSize(1);
	}

	@Test
	void anAgentWithoutACheckIsOnlyHeldToItsSchema() {
		AgentDefinition agent = new AgentDefinition("test-agent", "p", List.of(), terminal, RunLimits.standard());

		AgentRunResult result = new AgentLoop(ScriptedLlmClient.of(submit("a", "anything")), recorder)
				.run(AgentRunRequest.manual(agent, "go"), context());

		assertThat(result).isInstanceOf(AgentRunResult.Completed.class);
	}

	@Test
	void aCheckThatThrowsFailsTheRunAsAnInternalError() {
		FinalAnswerCheck broken = (arguments, context) -> {
			throw new IllegalStateException("github is down");
		};

		assertThatThrownBy(() -> run(broken, ScriptedLlmClient.of(submit("a", "bug"))))
				.isInstanceOf(IllegalStateException.class);
		assertThat(recorder.finish.result()).isInstanceOfSatisfying(AgentRunResult.Failed.class,
				failed -> assertThat(failed.reason()).isEqualTo(FailureReason.INTERNAL_ERROR));
	}
}
