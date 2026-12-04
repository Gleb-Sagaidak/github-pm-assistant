package cz.cvut.pmassistant.agent.triage;

import static cz.cvut.pmassistant.agent.triage.TriageTestSupport.accepts;
import static cz.cvut.pmassistant.agent.triage.TriageTestSupport.categoriesOnly;
import static cz.cvut.pmassistant.agent.triage.TriageTestSupport.json;
import static cz.cvut.pmassistant.agent.triage.TriageTestSupport.slashLabels;
import static cz.cvut.pmassistant.agent.triage.TriageTestSupport.wordLabels;
import static org.assertj.core.api.Assertions.assertThat;

import java.util.ArrayList;
import java.util.List;

import org.junit.jupiter.api.Test;

import cz.cvut.pmassistant.llm.model.ToolSpec;

import tools.jackson.databind.JsonNode;

/** The terminal tool is built from the labels of the repository: nothing about them is known in advance (NFR11). */
class TriageSchemaFactoryTest {

	private static List<String> names(JsonNode array) {
		List<String> names = new ArrayList<>();
		array.forEach(node -> names.add(node.asString()));
		return names;
	}

	private static String answer(String category, String priority, String assignee) {
		return """
				{"issue_number": 12,
				 "category": {"value": "%s", "justification": "It crashes."},
				 "labels": [],
				 "priority": {"value": "%s", "justification": "Users are blocked."},
				 "assignee": {"value": %s, "justification": "Worked on it before."},
				 "evidence_issue_numbers": [4]}""".formatted(category, priority, assignee);
	}

	@Test
	void categoriesAndPrioritiesAreTheEnumsOfTheRepositoryLabelsWithTheMostUrgentFirst() {
		JsonNode properties = TriageSchemaFactory.schema(wordLabels()).get("properties");

		assertThat(names(properties.at("/category/properties/value/enum"))).containsExactly("bug", "feature");
		assertThat(names(properties.at("/priority/properties/value/enum"))).containsExactly("high", "low");
	}

	@Test
	void anotherRepositoryGivesAnotherSchemaWithoutAnyChangeInTheCode() {
		JsonNode properties = TriageSchemaFactory.schema(slashLabels()).get("properties");

		assertThat(names(properties.at("/category/properties/value/enum"))).containsExactly("type/bug", "type/chore");
		assertThat(names(properties.at("/priority/properties/value/enum"))).containsExactly("P1", "P2", "P3");
	}

	@Test
	void partsTheRepositoryHasNoLabelsForAreLeftOutOfTheSchema() {
		JsonNode schema = TriageSchemaFactory.schema(categoriesOnly());

		assertThat(schema.get("properties").propertyNames()).containsExactlyInAnyOrder("issue_number", "category",
				"assignee", "evidence_issue_numbers");
		assertThat(names(schema.get("required"))).doesNotContain("priority", "labels");
	}

	@Test
	void everyPropertyIsRequiredAndNothingElseIsAllowed() {
		JsonNode schema = TriageSchemaFactory.schema(wordLabels());

		assertThat(names(schema.get("required"))).containsExactlyInAnyOrder("issue_number", "category", "labels",
				"priority", "assignee", "evidence_issue_numbers");
		assertThat(schema.get("additionalProperties").asBoolean(true)).isFalse();
		assertThat(schema.at("/properties/category/additionalProperties").asBoolean(true)).isFalse();
	}

	@Test
	void theTerminalToolIsStrictAndNamedAsThePromptSays() {
		ToolSpec tool = TriageSchemaFactory.terminalTool(wordLabels());

		assertThat(tool.name()).isEqualTo("submit_triage_suggestion");
		assertThat(tool.strict()).isTrue();
	}

	@Test
	void anAnswerInTheLabelsOfTheRepositoryPassesAndOneInOtherLabelsDoesNot() {
		ToolSpec words = TriageSchemaFactory.terminalTool(wordLabels());

		assertThat(accepts(words, answer("bug", "high", "\"alice\""))).isTrue();
		assertThat(accepts(words, answer("type/bug", "high", "\"alice\""))).isFalse();
		assertThat(accepts(words, answer("bug", "P1", "\"alice\""))).isFalse();
	}

	@Test
	void theAssigneeMayBeNullButNotMissing() {
		ToolSpec words = TriageSchemaFactory.terminalTool(wordLabels());

		assertThat(accepts(words, answer("bug", "low", "null"))).isTrue();
		assertThat(accepts(words, answer("bug", "low", "null").replace("\"assignee\"", "\"owner\""))).isFalse();
	}

	@Test
	void aSuggestionWithoutItsReasonIsRejected() {
		ToolSpec words = TriageSchemaFactory.terminalTool(wordLabels());
		String noReason = answer("bug", "low", "null").replace(", \"justification\": \"It crashes.\"", "");

		assertThat(accepts(words, noReason)).isFalse();
	}

	@Test
	void anAnswerIsReadIntoATriageResult() {
		TriageResult result = TriageResult.parse(json(answer("bug", "high", "\"alice\"")));

		assertThat(result.issueNumber()).isEqualTo(12);
		assertThat(result.category().value()).isEqualTo("bug");
		assertThat(result.priority().justification()).isEqualTo("Users are blocked.");
		assertThat(result.assignee().value()).isEqualTo("alice");
		assertThat(result.labels()).isEmpty();
		assertThat(result.evidenceIssueNumbers()).containsExactly(4);
	}

	@Test
	void partsThatAreLeftOutOfTheSchemaAreNullInTheResult() {
		TriageResult result = TriageResult.parse(json("""
				{"issue_number": 3, "category": {"value": "bug", "justification": "x"},
				 "assignee": {"value": null, "justification": "No history."},
				 "evidence_issue_numbers": []}"""));

		assertThat(result.priority()).isNull();
		assertThat(result.labels()).isEmpty();
		assertThat(result.assignee().value()).isNull();
	}
}
