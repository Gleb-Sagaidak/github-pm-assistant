package cz.cvut.pmassistant.agent.triage.tools;

import static cz.cvut.pmassistant.agent.triage.TriageTestSupport.context;
import static cz.cvut.pmassistant.agent.triage.TriageTestSupport.json;
import static cz.cvut.pmassistant.agent.triage.TriageTestSupport.slashLabels;
import static cz.cvut.pmassistant.agent.triage.TriageTestSupport.wordLabels;
import static org.assertj.core.api.Assertions.assertThat;

import org.junit.jupiter.api.Test;

import cz.cvut.pmassistant.agent.ToolOutcome;

import tools.jackson.databind.JsonNode;

/** The labels come from the snapshot of the run; the tool asks nobody. */
class ListLabelsToolTest {

	private static JsonNode labels(ToolOutcome outcome) {
		assertThat(outcome.isError()).isFalse();
		return json(outcome.content()).get("labels");
	}

	@Test
	void everyLabelIsShownWithItsRoleMeaningAndRank() {
		JsonNode labels = labels(new ListLabelsTool(wordLabels()).execute(json("{}"), context()));

		assertThat(labels).hasSize(5);
		assertThat(labels.get(0).get("name").asString()).isEqualTo("bug");
		assertThat(labels.get(0).get("role").asString()).isEqualTo("category");
		assertThat(labels.get(0).get("meaning").asString()).isEqualTo("Something does not work as documented");
		assertThat(labels.get(0).has("rank")).isFalse();
		assertThat(labels.get(2).get("name").asString()).isEqualTo("high");
		assertThat(labels.get(2).get("rank").asInt()).isEqualTo(1);
		assertThat(labels.get(4).get("role").asString()).isEqualTo("topic");
	}

	@Test
	void aTopicWithoutAnyMeaningHasNullForIt() {
		JsonNode labels = labels(new ListLabelsTool(wordLabels()).execute(json("{}"), context()));

		assertThat(labels.get(4).get("meaning").isNull()).isTrue();
	}

	@Test
	void anotherRepositoryShowsItsOwnLabels() {
		JsonNode labels = labels(new ListLabelsTool(slashLabels()).execute(json("{}"), context()));

		assertThat(labels).extracting(label -> label.get("name").asString())
				.containsExactly("type/bug", "type/chore", "P1", "P2", "P3", "team-api");
	}
}
