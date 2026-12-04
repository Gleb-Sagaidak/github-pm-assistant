package cz.cvut.pmassistant.audit.persistence;

import java.time.Instant;
import java.util.Map;
import java.util.UUID;

import org.hibernate.annotations.Immutable;
import org.hibernate.annotations.JdbcTypeCode;
import org.hibernate.type.SqlTypes;

import cz.cvut.pmassistant.audit.AuditEvent;

import jakarta.persistence.Column;
import jakarta.persistence.Entity;
import jakarta.persistence.GeneratedValue;
import jakarta.persistence.GenerationType;
import jakarta.persistence.Id;
import jakarta.persistence.Table;

/**
 * A stored audit event. Created once, never changed: the entity is immutable for Hibernate, which therefore never
 * sends an {@code UPDATE} for it, not even when it believes a JSON payload differs from the stored one.
 */
@Entity
@Immutable
@Table(name = "audit_event")
public class AuditEntry {

	@Id
	@GeneratedValue(strategy = GenerationType.IDENTITY)
	private Long id;

	@Column(name = "occurred_at", nullable = false)
	private Instant occurredAt;

	@Column(name = "workspace_id")
	private UUID workspaceId;

	@Column(nullable = false)
	private String type;

	@Column(nullable = false)
	private String actor;

	@Column(name = "run_id")
	private UUID runId;

	@Column(name = "suggestion_id")
	private UUID suggestionId;

	@Column(name = "issue_number")
	private Integer issueNumber;

	@JdbcTypeCode(SqlTypes.JSON)
	private Map<String, Object> payload;

	protected AuditEntry() {
		// for JPA
	}

	public static AuditEntry of(AuditEvent event, Instant occurredAt) {
		AuditEntry entry = new AuditEntry();
		entry.occurredAt = occurredAt;
		entry.workspaceId = event.workspaceId();
		entry.type = event.type().name();
		entry.actor = event.actor();
		entry.runId = event.runId();
		entry.suggestionId = event.suggestionId();
		entry.issueNumber = event.issueNumber();
		entry.payload = event.payload();
		return entry;
	}

	public Long getId() {
		return id;
	}

	public Instant getOccurredAt() {
		return occurredAt;
	}

	public UUID getWorkspaceId() {
		return workspaceId;
	}

	public String getType() {
		return type;
	}

	public String getActor() {
		return actor;
	}

	public UUID getRunId() {
		return runId;
	}

	public UUID getSuggestionId() {
		return suggestionId;
	}

	public Integer getIssueNumber() {
		return issueNumber;
	}

	public Map<String, Object> getPayload() {
		return payload;
	}
}
