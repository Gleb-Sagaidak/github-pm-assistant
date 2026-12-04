package cz.cvut.pmassistant.agent.triage;

import static cz.cvut.pmassistant.agent.triage.TriageTestSupport.REPO;
import static cz.cvut.pmassistant.agent.triage.TriageTestSupport.TARGET;
import static cz.cvut.pmassistant.agent.triage.TriageTestSupport.closed;
import static cz.cvut.pmassistant.agent.triage.TriageTestSupport.context;
import static cz.cvut.pmassistant.agent.triage.TriageTestSupport.issue;
import static cz.cvut.pmassistant.agent.triage.TriageTestSupport.json;
import static cz.cvut.pmassistant.agent.triage.TriageTestSupport.slashLabels;
import static cz.cvut.pmassistant.agent.triage.TriageTestSupport.user;
import static cz.cvut.pmassistant.agent.triage.TriageTestSupport.wordLabels;
import static org.assertj.core.api.Assertions.assertThat;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.times;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.when;

import java.util.List;

import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;

import cz.cvut.pmassistant.agent.AgentDefinition;
import cz.cvut.pmassistant.agent.AgentLoop;
import cz.cvut.pmassistant.agent.AgentRunRequest;
import cz.cvut.pmassistant.agent.AgentRunResult;
import cz.cvut.pmassistant.agent.FailureReason;
import cz.cvut.pmassistant.agent.RecordingRunRecorder;
import cz.cvut.pmassistant.agent.RunLimits;
import cz.cvut.pmassistant.github.GitHubReader;
import cz.cvut.pmassistant.llm.fake.ScriptedLlmClient;
import cz.cvut.pmassistant.llm.model.ContentPart;
import cz.cvut.pmassistant.llm.model.LlmResponse;
import cz.cvut.pmassistant.llm.model.Usage;
import cz.cvut.pmassistant.tenant.labels.LabelSnapshot;

import tools.jackson.databind.JsonNode;

/** The whole agent on a scripted model: the tools it has, the answer it may give and what happens to a bad one. */
class TriageAgentTest {

	private static final Usage USAGE = new Usage(100, 20, 0);

	private final GitHubReader reader = mock(GitHubReader.class);

	@BeforeEach
	void aRepositoryWithAnEarlierSimilarIssue() {
		when(reader.getIssue(REPO, 12)).thenReturn(
				issue(12, "Login crashes with an empty password", "It crashes right after I press the button."));
		when(reader.listIssues(any(), any(), any())).thenReturn(List.of(
				issue(12, "Login crashes with an empty password", "It crashes right after I press the button."),
				closed(issue(3, "Crash on login with empty password", "", List.of("bug", "high"), List.of("alice"), 0)),
				issue(5, "Dark mode for the settings page", "")));
		when(reader.listCollaborators(REPO)).thenReturn(List.of(user("alice"), user("bob")));
	}

	private AgentRunResult run(LabelSnapshot labels, ScriptedLlmClient llm) {
		AgentDefinition agent = TriageAgentFactory.create(reader, TARGET, labels, RunLimits.standard());
		return new AgentLoop(llm, new RecordingRunRecorder()).run(
				AgentRunRequest.manual(agent, TriagePromptBuilder.firstMessage(TARGET, java.time.LocalDate.of(2026, 11, 25))),
				context());
	}

	private static LlmResponse calls(ContentPart.ToolCall... calls) {
		return LlmResponse.ofToolCalls(USAGE, calls);
	}

	private static ContentPart.ToolCall call(String id, String tool, String arguments) {
		return new ContentPart.ToolCall(id, tool, json(arguments));
	}

	private static LlmResponse submit(String id, String category, String assignee, String evidence) {
		return calls(call(id, "submit_triage_suggestion", """
				{"issue_number": 12,
				 "category": {"value": "%s", "justification": "It crashes, like #3."},
				 "labels": [],
				 "priority": {"value": "high", "justification": "Login is blocked."},
				 "assignee": {"value": %s, "justification": "Alice fixed #3."},
				 "evidence_issue_numbers": %s}""".formatted(category, assignee, evidence)));
	}

	@Test
	void theAgentReadsLooksForSimilarIssuesAndSubmitsAValidSuggestion() {
		ScriptedLlmClient llm = ScriptedLlmClient.of(
				calls(call("a", "get_issue", "{\"number\":12}"),
						call("b", "search_similar_issues", "{\"query\":\"login crashes empty password\"}")),
				calls(call("c", "list_labels", "{}"), call("d", "get_assignee_candidates", "{}")),
				submit("e", "bug", "\"alice\"", "[3]"));

		AgentRunResult result = run(wordLabels(), llm);

		assertThat(result).isInstanceOf(AgentRunResult.Completed.class);
		TriageResult suggestion = TriageResult.parse(((AgentRunResult.Completed) result).finalArguments());
		assertThat(suggestion.category().value()).isEqualTo("bug");
		assertThat(suggestion.assignee().value()).isEqualTo("alice");
		assertThat(suggestion.evidenceIssueNumbers()).containsExactly(3);
		assertThat(llm.callCount()).isEqualTo(3);
		// The tools answered: the model's second request carries their results, one message for the parallel calls.
		List<ContentPart> answers = llm.requests().get(1).messages().get(2).parts();
		assertThat(answers).hasSize(2).allSatisfy(part -> assertThat(((ContentPart.ToolResult) part).isError()).isFalse());
		assertThat(((ContentPart.ToolResult) answers.get(1)).content()).contains("\"number\":3");
	}

	@Test
	void gitHubIsAskedOnceForTheIssuesAndOnceForTheCollaboratorsWhateverTheToolsAndTheCheckDo() {
		ScriptedLlmClient llm = ScriptedLlmClient.of(
				calls(call("a", "search_similar_issues", "{\"query\":\"login crash\"}"),
						call("b", "get_assignee_candidates", "{}")),
				submit("c", "bug", "\"alice\"", "[3]"));

		run(wordLabels(), llm);

		verify(reader, times(1)).listIssues(any(), any(), any());
		verify(reader, times(1)).listCollaborators(REPO);
	}

	@Test
	void aSuggestionThatNamesAnUnknownPersonIsReturnedToTheModelOnceAndMayBeCorrected() {
		ScriptedLlmClient llm = ScriptedLlmClient.of(
				submit("a", "bug", "\"mallory\"", "[3]"), submit("b", "bug", "null", "[3]"));

		AgentRunResult result = run(wordLabels(), llm);

		assertThat(result).isInstanceOf(AgentRunResult.Completed.class);
		ContentPart.ToolResult complaint = (ContentPart.ToolResult) llm.requests().get(1).messages().get(2).parts().get(0);
		assertThat(complaint.isError()).isTrue();
		assertThat(complaint.content()).contains("not acceptable", "assignee 'mallory' is not a collaborator");
	}

	@Test
	void anInvalidSuggestionTwiceFailsTheRunAndGivesNoResult() {
		ScriptedLlmClient llm = ScriptedLlmClient.of(
				submit("a", "bug", "\"mallory\"", "[3]"), submit("b", "bug", "\"alice\"", "[3, 77]"));

		AgentRunResult result = run(wordLabels(), llm);

		assertThat(result).isInstanceOfSatisfying(AgentRunResult.Failed.class, failed -> {
			assertThat(failed.reason()).isEqualTo(FailureReason.INVALID_FINAL_ANSWER);
			assertThat(failed.detail()).contains("twice", "#77");
		});
	}

	@Test
	void aCategoryOutsideTheRepositoryLabelsNeverGetsPastTheSchema() {
		ScriptedLlmClient llm = ScriptedLlmClient.of(
				submit("a", "type/bug", "null", "[]"), submit("b", "type/bug", "null", "[]"));

		AgentRunResult result = run(wordLabels(), llm);

		assertThat(result).isInstanceOfSatisfying(AgentRunResult.Failed.class, failed -> {
			assertThat(failed.reason()).isEqualTo(FailureReason.INVALID_FINAL_ANSWER);
			assertThat(failed.detail()).contains("category");
		});
	}

	@Test
	void twoRepositoriesWithDifferentLabelsGiveTwoDifferentAgentsFromTheSameCode() {
		ScriptedLlmClient words = ScriptedLlmClient.of(submit("a", "bug", "null", "[]"));
		ScriptedLlmClient slashes = ScriptedLlmClient.of(calls(call("a", "submit_triage_suggestion", """
				{"issue_number": 12,
				 "category": {"value": "type/bug", "justification": "A defect."},
				 "labels": [{"value": "team-api", "justification": "It is the API."}],
				 "priority": {"value": "P1", "justification": "Production is down."},
				 "assignee": {"value": null, "justification": "Nobody fits."},
				 "evidence_issue_numbers": []}""")));

		assertThat(run(wordLabels(), words)).isInstanceOf(AgentRunResult.Completed.class);
		assertThat(run(slashLabels(), slashes)).isInstanceOf(AgentRunResult.Completed.class);

		JsonNode wordSchema = words.lastRequest().tools().getLast().inputSchema();
		JsonNode slashSchema = slashes.lastRequest().tools().getLast().inputSchema();
		assertThat(wordSchema).isNotEqualTo(slashSchema);
		assertThat(wordSchema.at("/properties/priority/properties/value/enum")).extracting(JsonNode::asString)
				.containsExactly("high", "low");
		assertThat(slashSchema.at("/properties/priority/properties/value/enum")).extracting(JsonNode::asString)
				.containsExactly("P1", "P2", "P3");
		assertThat(words.lastRequest().system()).contains("`bug`").doesNotContain("type/bug");
		assertThat(slashes.lastRequest().system()).contains("`type/bug`").doesNotContain("`feature`");
	}

	@Test
	void theAgentOffersTheFiveReadToolsAndOneTerminalTool() {
		ScriptedLlmClient llm = ScriptedLlmClient.of(submit("a", "bug", "null", "[]"));

		run(wordLabels(), llm);

		assertThat(llm.lastRequest().tools()).extracting(tool -> tool.name()).containsExactly("get_issue",
				"search_similar_issues", "get_issue_history", "list_labels", "get_assignee_candidates",
				"submit_triage_suggestion");
		assertThat(llm.lastRequest().messages().get(0).parts().get(0)).isInstanceOfSatisfying(ContentPart.Text.class,
				text -> assertThat(text.text()).contains("#12", "cvut-team/pm", "2026-11-25"));
	}
}
