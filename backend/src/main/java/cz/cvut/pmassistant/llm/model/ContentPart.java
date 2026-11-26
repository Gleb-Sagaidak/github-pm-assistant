package cz.cvut.pmassistant.llm.model;

import java.util.Objects;

import tools.jackson.databind.JsonNode;

/**
 * One piece of a message. The domain only knows what the agent loop needs; everything provider-specific is
 * translated by the adapter at the edge (no provider classes appear in this model).
 */
public sealed interface ContentPart {

	/** Plain text. */
	record Text(String text) implements ContentPart {

		public Text {
			Objects.requireNonNull(text, "text");
		}
	}

	/** The model asks for a tool to be run. {@code id} links the call to its {@link ToolResult}. */
	record ToolCall(String id, String name, JsonNode arguments) implements ContentPart {

		public ToolCall {
			Objects.requireNonNull(id, "id");
			Objects.requireNonNull(name, "name");
			Objects.requireNonNull(arguments, "arguments");
		}
	}

	/** The outcome of a tool call, sent back to the model. {@code isError} tells the model it failed. */
	record ToolResult(String toolCallId, String content, boolean isError) implements ContentPart {

		public ToolResult {
			Objects.requireNonNull(toolCallId, "toolCallId");
			Objects.requireNonNull(content, "content");
		}
	}
}
