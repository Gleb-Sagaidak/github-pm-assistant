package cz.cvut.pmassistant.agent.triage;

import java.util.List;

import com.fasterxml.jackson.annotation.JsonProperty;

import tools.jackson.databind.JsonNode;
import tools.jackson.databind.json.JsonMapper;

/**
 * What the triage agent proposes for one issue: the arguments of {@code submit_triage_proposal} once they have
 * passed the schema and the domain check. Every suggestion carries its reason, so the team lead can judge it.
 *
 * @param category               null if the repository has no category labels
 * @param labels                 topic labels to add; empty if there is nothing to add or the repository has none
 * @param priority               null if the repository has no priority labels
 * @param assignee               its value is null when the agent could not pick anybody
 * @param evidenceIssueNumbers   issues the suggestion rests on, for example similar ones that were already triaged
 */
public record TriageResult(
		@JsonProperty("issue_number") int issueNumber,
		Choice category,
		List<Choice> labels,
		Choice priority,
		Choice assignee,
		@JsonProperty("evidence_issue_numbers") List<Integer> evidenceIssueNumbers) {

	private static final JsonMapper MAPPER = JsonMapper.builder().build();

	/** One suggested value with the reason for it. */
	public record Choice(String value, String justification) {
	}

	public TriageResult {
		labels = labels == null ? List.of() : List.copyOf(labels);
		evidenceIssueNumbers = evidenceIssueNumbers == null ? List.of() : List.copyOf(evidenceIssueNumbers);
	}

	/** Reads the arguments of the terminal call; they have matched the schema of {@link TriageSchemaFactory}. */
	public static TriageResult parse(JsonNode arguments) {
		return MAPPER.treeToValue(arguments, TriageResult.class);
	}
}
