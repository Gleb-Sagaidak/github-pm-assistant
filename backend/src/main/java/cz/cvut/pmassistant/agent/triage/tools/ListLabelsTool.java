package cz.cvut.pmassistant.agent.triage.tools;

import java.util.Locale;

import cz.cvut.pmassistant.agent.RunContext;
import cz.cvut.pmassistant.agent.Tool;
import cz.cvut.pmassistant.agent.ToolOutcome;
import cz.cvut.pmassistant.llm.model.ToolSpec;
import cz.cvut.pmassistant.tenant.labels.LabelSnapshot;

import tools.jackson.databind.JsonNode;
import tools.jackson.databind.node.ArrayNode;
import tools.jackson.databind.node.ObjectNode;

/**
 * Shows the labels the agent may use, with the role and the meaning the team lead gave each. It reads the
 * snapshot taken when the run started and asks nobody, so it cannot disagree with the schema of the result.
 */
public final class ListLabelsTool implements Tool {

	private static final ToolSpec SPEC = ToolJson.spec("list_labels", """
			Lists the labels of this repository that you may use, each with its role and its meaning. The role is \
			CATEGORY (the kind of issue: pick exactly one), PRIORITY (how urgent; listed from most urgent, pick \
			exactly one) or TOPIC (an area or component: pick any that fit). Call it once before you decide. It \
			shows only labels you are allowed to propose: other labels of the repository are not for you to set or \
			remove, and no new label can be created.""", """
			{"type":"object","properties":{},"additionalProperties":false}""");

	private final LabelSnapshot labels;

	public ListLabelsTool(LabelSnapshot labels) {
		this.labels = labels;
	}

	@Override
	public ToolSpec spec() {
		return SPEC;
	}

	@Override
	public ToolOutcome execute(JsonNode arguments, RunContext context) {
		ObjectNode result = ToolJson.object();
		ArrayNode list = result.putArray("labels");
		for (LabelSnapshot.Entry entry : labels.labels()) {
			ObjectNode label = list.addObject();
			label.put("name", entry.name());
			label.put("role", entry.role().name().toLowerCase(Locale.ROOT));
			label.put("meaning", entry.definition() != null ? entry.definition() : entry.description());
			if (entry.priorityRank() != null) {
				label.put("rank", entry.priorityRank());
			}
		}
		return ToolJson.plain(result);
	}
}
