package cz.cvut.pmassistant.agent.triage;

import static cz.cvut.pmassistant.agent.triage.TriageTestSupport.NOW;
import static cz.cvut.pmassistant.agent.triage.TriageTestSupport.REPO;
import static cz.cvut.pmassistant.agent.triage.TriageTestSupport.json;
import static cz.cvut.pmassistant.agent.triage.TriageTestSupport.workspace;
import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;

import java.time.Clock;
import java.time.Duration;
import java.time.ZoneOffset;
import java.util.Arrays;
import java.util.List;
import java.util.UUID;

import org.junit.jupiter.api.Test;

import cz.cvut.pmassistant.agent.AgentLoop;
import cz.cvut.pmassistant.agent.FailureReason;
import cz.cvut.pmassistant.agent.RecordingRunRecorder;
import cz.cvut.pmassistant.agent.UntrustedContent;
import cz.cvut.pmassistant.agent.triage.LabelRoleSuggester.Candidate;
import cz.cvut.pmassistant.agent.triage.LabelRoleSuggester.Outcome;
import cz.cvut.pmassistant.config.AppProperties;
import cz.cvut.pmassistant.llm.LlmUnavailableException;
import cz.cvut.pmassistant.llm.LlmUnavailableException.Reason;
import cz.cvut.pmassistant.llm.fake.ScriptedLlmClient;
import cz.cvut.pmassistant.llm.model.ContentPart;
import cz.cvut.pmassistant.llm.model.LlmResponse;
import cz.cvut.pmassistant.llm.model.Usage;
import cz.cvut.pmassistant.tenant.labels.LabelRole;
import cz.cvut.pmassistant.tenant.labels.RoleSuggestion;

/** The model suggests a role for every label; whatever it gets wrong is sent back once, and never stored. */
class LabelRoleSuggesterTest {

	private static final List<Candidate> LABELS = List.of(
			new Candidate("bug", "Something is broken", 40),
			new Candidate("enhancement", "A new feature or request", 25),
			new Candidate("P1", null, 3),
			new Candidate("P2", null, 9),
			new Candidate("area: api", "Backend API", 17),
			new Candidate("wontfix", "This will not be worked on", 2));

	private static AppProperties properties() {
		return new AppProperties(
				new AppProperties.Github("1", "slug", "key.pem", "cid", "secret", null, "2026-03-10"),
				new AppProperties.Llm("http://localhost:11434/v1", null, "model"),
				new AppProperties.Defaults(1000, 2, Duration.ofMinutes(15)),
				new AppProperties.Triage(new AppProperties.Limits(10, Duration.ofSeconds(90), 60_000,
						Duration.ofSeconds(30), 4096)));
	}

	private Outcome suggest(ScriptedLlmClient llm, List<Candidate> candidates) {
		LabelRoleSuggester suggester = new LabelRoleSuggester(new AgentLoop(llm, new RecordingRunRecorder()),
				Clock.fixed(NOW, ZoneOffset.UTC), properties());
		return suggester.suggest(workspace(), UUID.randomUUID(), REPO, candidates, 100);
	}

	private static String entry(String name, String role, String definition, Integer rank) {
		return """
				{"name": "%s", "role": "%s", "definition": %s, "priority_rank": %s, "reason": "Because."}"""
				.formatted(name, role, definition == null ? "null" : "\"" + definition + "\"", rank);
	}

	private static LlmResponse answer(String... entries) {
		return LlmResponse.ofToolCall("a", "submit_label_roles", json("{\"labels\": [" + String.join(",", entries) + "]}"),
				new Usage(500, 200, 0));
	}

	/** A good answer for {@link #LABELS}, in which one entry can be replaced to spoil it. */
	private static String[] good() {
		return new String[] { entry("bug", "CATEGORY", "Something does not work.", null),
				entry("enhancement", "CATEGORY", "A request for new behaviour.", null),
				entry("P1", "PRIORITY", "Production is affected.", 1), entry("P2", "PRIORITY", "Important.", 2),
				entry("area: api", "TOPIC", null, null), entry("wontfix", "IGNORE", null, null) };
	}

	private static String[] with(int index, String replacement) {
		String[] entries = good();
		entries[index] = replacement;
		return entries;
	}

	@Test
	void everyLabelGetsARoleAndTheAnswerBecomesSuggestions() {
		Outcome outcome = suggest(ScriptedLlmClient.of(answer(good())), LABELS);

		assertThat(outcome).isInstanceOfSatisfying(Outcome.Suggested.class, suggested -> {
			assertThat(suggested.suggestions()).hasSize(6);
			assertThat(suggested.suggestions().get(0)).isEqualTo(
					new RoleSuggestion("bug", LabelRole.CATEGORY, "Something does not work.", null));
			assertThat(suggested.suggestions().get(2)).isEqualTo(
					new RoleSuggestion("P1", LabelRole.PRIORITY, "Production is affected.", 1));
			assertThat(suggested.suggestions().get(4)).isEqualTo(
					new RoleSuggestion("area: api", LabelRole.TOPIC, null, null));
			assertThat(suggested.runId()).isNotNull();
		});
	}

	@Test
	void theModelIsToldTheLabelsAsUntrustedDataWithHowOftenEachIsUsedAndHasNoToolsToReadWith() {
		ScriptedLlmClient llm = ScriptedLlmClient.of(answer(good()));

		suggest(llm, LABELS);

		assertThat(llm.lastRequest().tools()).extracting(tool -> tool.name()).containsExactly("submit_label_roles");
		assertThat(llm.lastRequest().system()).contains(UntrustedContent.PROMPT_NOTE).contains("`IGNORE`");
		String message = ((ContentPart.Text) llm.lastRequest().messages().get(0).parts().get(0)).text();
		assertThat(message).contains("6 labels of cvut-team/pm", "latest 100 issues")
				.contains("<untrusted_issue_content>").contains("\"used_by_recent_issues\":40");
	}

	@Test
	void aLabelThatIsNotInTheRepositoryIsRefusedByTheSchemaAndMayBeCorrected() {
		ScriptedLlmClient llm = ScriptedLlmClient.of(answer(with(4, entry("area: invented", "TOPIC", null, null))),
				answer(good()));

		Outcome outcome = suggest(llm, LABELS);

		assertThat(outcome).isInstanceOf(Outcome.Suggested.class);
		assertThat(llm.callCount()).isEqualTo(2);
	}

	@Test
	void aLabelLeftOutAndALabelGivenTwiceAreRefused() {
		String[] left = good();
		String[] twice = good();
		twice[5] = entry("bug", "IGNORE", null, null);
		ScriptedLlmClient llm = ScriptedLlmClient.of(answer(Arrays.copyOf(left, 5)), answer(twice));

		Outcome outcome = suggest(llm, LABELS);

		assertThat(outcome).isInstanceOfSatisfying(Outcome.Failed.class, failed -> {
			assertThat(failed.reason()).isEqualTo(FailureReason.INVALID_FINAL_ANSWER);
			assertThat(failed.detail()).contains("twice", "label 'bug' has more than one entry", "wontfix");
		});
	}

	@Test
	void twoPrioritiesWithTheSameRankAreRefusedAndTheModelMayFixIt() {
		ScriptedLlmClient llm = ScriptedLlmClient.of(answer(with(3, entry("P2", "PRIORITY", "Important.", 1))),
				answer(good()));

		Outcome outcome = suggest(llm, LABELS);

		assertThat(outcome).isInstanceOf(Outcome.Suggested.class);
		ContentPart.ToolResult complaint = (ContentPart.ToolResult) llm.requests().get(1).messages().get(2).parts().get(0);
		assertThat(complaint.content()).contains("rank 1 is given to both 'P1' and 'P2'");
	}

	@Test
	void ranksBelongToPrioritiesOnlyAndPrioritiesNeedOne() {
		ScriptedLlmClient noRank = ScriptedLlmClient.of(answer(with(2, entry("P1", "PRIORITY", "Production.", null))),
				answer(with(2, entry("P1", "PRIORITY", "Production.", 0))));
		ScriptedLlmClient extraRank = ScriptedLlmClient.of(answer(with(1, entry("enhancement", "CATEGORY", "New.", 3))),
				answer(with(1, entry("enhancement", "CATEGORY", "New.", 3))));

		assertThat(suggest(noRank, LABELS)).isInstanceOfSatisfying(Outcome.Failed.class,
				failed -> assertThat(failed.detail()).contains("'P1' needs a rank"));
		assertThat(suggest(extraRank, LABELS)).isInstanceOfSatisfying(Outcome.Failed.class,
				failed -> assertThat(failed.detail()).contains("only a PRIORITY label has a rank"));
	}

	@Test
	void aCategoryOrPriorityWithoutADefinitionIsRefused() {
		ScriptedLlmClient llm = ScriptedLlmClient.of(answer(with(0, entry("bug", "CATEGORY", null, null))),
				answer(with(0, entry("bug", "CATEGORY", "  ", null))));

		assertThat(suggest(llm, LABELS)).isInstanceOfSatisfying(Outcome.Failed.class,
				failed -> assertThat(failed.detail()).contains("'bug' is a CATEGORY and needs a definition"));
	}

	@Test
	void aTooLongDefinitionIsRefused() {
		String tooLong = "x".repeat(LabelRoleSuggester.MAX_DEFINITION_LENGTH + 1);
		ScriptedLlmClient llm = ScriptedLlmClient.of(answer(with(0, entry("bug", "CATEGORY", tooLong, null))),
				answer(with(0, entry("bug", "CATEGORY", tooLong, null))));

		assertThat(suggest(llm, LABELS)).isInstanceOfSatisfying(Outcome.Failed.class,
				failed -> assertThat(failed.detail()).contains("definition of 'bug' is too long"));
	}

	@Test
	void anUnavailableModelIsAFailureNotAnException() {
		ScriptedLlmClient llm = ScriptedLlmClient.of(new LlmUnavailableException(Reason.TIMEOUT, "no answer"));

		assertThat(suggest(llm, LABELS)).isInstanceOfSatisfying(Outcome.Failed.class,
				failed -> assertThat(failed.reason()).isEqualTo(FailureReason.LLM_UNAVAILABLE));
	}

	@Test
	void aRepositoryWithoutLabelsHasNothingToSuggest() {
		assertThatThrownBy(() -> suggest(ScriptedLlmClient.of(), List.of())).isInstanceOf(IllegalArgumentException.class);
	}
}
