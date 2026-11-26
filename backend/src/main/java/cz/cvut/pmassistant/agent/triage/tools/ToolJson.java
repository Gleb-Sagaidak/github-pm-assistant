package cz.cvut.pmassistant.agent.triage.tools;

import java.time.Instant;

import cz.cvut.pmassistant.agent.ToolOutcome;
import cz.cvut.pmassistant.agent.UntrustedContent;
import cz.cvut.pmassistant.llm.model.ToolSpec;

import tools.jackson.databind.JsonNode;
import tools.jackson.databind.json.JsonMapper;
import tools.jackson.databind.node.ArrayNode;
import tools.jackson.databind.node.ObjectNode;

/**
 * What the triage tools share: compact JSON for the model (not the raw GitHub answers, which cost tokens and
 * carry more text than needed), cutting long texts, and the wrapper that marks issue text as untrusted.
 */
final class ToolJson {

	private static final JsonMapper MAPPER = JsonMapper.builder().build();

	private ToolJson() {
	}

	static ObjectNode object() {
		return MAPPER.createObjectNode();
	}

	static ArrayNode array() {
		return MAPPER.createArrayNode();
	}

	/** A read tool. The schema is given as JSON text; the arguments the model sends are checked against it. */
	static ToolSpec spec(String name, String description, String inputSchema) {
		return new ToolSpec(name, description, MAPPER.readTree(inputSchema), false);
	}

	/** A result with no text written by users, such as counts and names of labels. */
	static ToolOutcome plain(JsonNode result) {
		return ToolOutcome.ok(result.toString());
	}

	/** A result that carries titles, texts or comments of issues: all of it is marked as data, not instructions. */
	static ToolOutcome untrusted(JsonNode result) {
		return ToolOutcome.ok(UntrustedContent.wrap(result.toString()));
	}

	/** At most {@code limit} characters; a cut text says so, so the model does not take it for the whole. */
	static String truncate(String text, int limit) {
		if (text == null) {
			return "";
		}
		return text.length() <= limit ? text : text.substring(0, limit) + "... [cut: " + (text.length() - limit)
				+ " more characters]";
	}

	static String time(Instant instant) {
		return instant == null ? null : instant.toString();
	}
}
