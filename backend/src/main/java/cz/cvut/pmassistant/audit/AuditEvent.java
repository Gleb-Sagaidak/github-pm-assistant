package cz.cvut.pmassistant.audit;

import java.util.Map;
import java.util.Objects;
import java.util.UUID;

/**
 * One thing to write into the audit log.
 *
 * @param workspaceId the workspace it happened in; null only for events that belong to none
 * @param actor       who did it: a GitHub login, {@code system} or an agent name
 * @param runId       the agent run it belongs to, or null
 * @param suggestionId  the suggestion it belongs to, or null
 * @param issueNumber the issue it is about, or null
 * @param payload     the details, as plain JSON-compatible values; may be null
 */
public record AuditEvent(UUID workspaceId, AuditEventType type, String actor, UUID runId, UUID suggestionId,
		Integer issueNumber, Map<String, Object> payload) {

	public AuditEvent {
		Objects.requireNonNull(type, "type");
		Objects.requireNonNull(actor, "actor");
	}

	/** An event that is not tied to a run, suggestion or issue. */
	public static AuditEvent of(AuditEventType type, UUID workspaceId, String actor, Map<String, Object> payload) {
		return new AuditEvent(workspaceId, type, actor, null, null, null, payload);
	}
}
