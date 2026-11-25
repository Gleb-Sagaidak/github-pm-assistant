package cz.cvut.pmassistant.agent.triage;

import java.util.List;

import cz.cvut.pmassistant.llm.model.ToolSpec;
import cz.cvut.pmassistant.tenant.labels.LabelSnapshot;

import tools.jackson.databind.JsonNode;
import tools.jackson.databind.json.JsonMapper;
import tools.jackson.databind.node.ArrayNode;
import tools.jackson.databind.node.ObjectNode;

/**
 * Builds the terminal tool of the triage agent from the labels of one repository (NFR11). Categories and
 * priorities are an {@code enum} of the repository's own label names, so the model cannot propose a label the
 * repository does not use; a part the repository has no labels for is left out of the schema altogether.
 * <p>
 * Topic labels and assignees are plain strings: an enum of all of them would make the schema large and change
 * with every new label. {@link TriageResultValidator} checks those.
 * <p>
 * The schema depends only on the label snapshot, so it is the same for every run on the same repository.
 */
public final class TriageSchemaFactory {

	public static final String TOOL_NAME = "submit_triage_proposal";

	private static final JsonMapper MAPPER = JsonMapper.builder().build();

	private TriageSchemaFactory() {
	}

	public static ToolSpec terminalTool(LabelSnapshot labels) {
		return new ToolSpec(TOOL_NAME, """
				Submit the triage proposal for the issue. Call it exactly once, as your last step, after you have read \
				the issue and looked at similar issues, the labels and the people who could take it. Nothing is changed \
				on GitHub by this call: a person reviews the proposal first. Give a short reason for every suggestion. \
				Use only the labels and the people that the tools showed you.""", schema(labels), true);
	}

	public static JsonNode schema(LabelSnapshot labels) {
		ObjectNode properties = MAPPER.createObjectNode();
		ArrayNode required = MAPPER.createArrayNode();

		property(properties, required, "issue_number", MAPPER.createObjectNode().put("type", "integer")
				.put("description", "The number of the issue you triaged."));
		if (!labels.categories().isEmpty()) {
			property(properties, required, "category", choice(enumOf(labels.categories()),
					"The kind of the issue: exactly one of the category labels."));
		}
		if (!labels.topics().isEmpty()) {
			ObjectNode topics = MAPPER.createObjectNode().put("type", "array").put("description",
					"Topic labels (area, component) to add. Empty if none fits.");
			topics.set("items", choice(MAPPER.createObjectNode().put("type", "string"),
					"The name of a topic label of the repository."));
			property(properties, required, "labels", topics);
		}
		if (!labels.priorities().isEmpty()) {
			property(properties, required, "priority", choice(enumOf(labels.priorities()),
					"How urgent the issue is: exactly one of the priority labels."));
		}
		ObjectNode assignee = MAPPER.createObjectNode();
		assignee.set("type", MAPPER.createArrayNode().add("string").add("null"));
		property(properties, required, "assignee", choice(assignee,
				"The login of a collaborator who should take the issue, or null if you cannot tell."));
		ObjectNode evidence = MAPPER.createObjectNode().put("type", "array").put("description",
				"Numbers of other issues your suggestions rest on, for example similar issues. Empty if none.");
		evidence.set("items", MAPPER.createObjectNode().put("type", "integer"));
		property(properties, required, "evidence_issue_numbers", evidence);

		ObjectNode schema = MAPPER.createObjectNode().put("type", "object");
		schema.set("properties", properties);
		schema.set("required", required);
		schema.put("additionalProperties", false);
		return schema;
	}

	private static void property(ObjectNode properties, ArrayNode required, String name, JsonNode schema) {
		properties.set(name, schema);
		required.add(name);
	}

	/** The enum of label names, in the order of the snapshot (priorities: most urgent first). */
	private static ObjectNode enumOf(List<LabelSnapshot.Entry> entries) {
		ArrayNode names = MAPPER.createArrayNode();
		entries.forEach(entry -> names.add(entry.name()));
		ObjectNode schema = MAPPER.createObjectNode().put("type", "string");
		schema.set("enum", names);
		return schema;
	}

	/** A value with the reason for it: both are required, nothing else is allowed. */
	private static ObjectNode choice(JsonNode value, String description) {
		ObjectNode properties = MAPPER.createObjectNode();
		properties.set("value", value);
		properties.set("justification", MAPPER.createObjectNode().put("type", "string").put("description",
				"Why: one or two sentences that refer to the issue or to the evidence."));
		ObjectNode choice = MAPPER.createObjectNode().put("type", "object").put("description", description);
		choice.set("properties", properties);
		choice.set("required", MAPPER.createArrayNode().add("value").add("justification"));
		choice.put("additionalProperties", false);
		return choice;
	}
}
