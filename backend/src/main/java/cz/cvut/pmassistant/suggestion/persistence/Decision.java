package cz.cvut.pmassistant.suggestion.persistence;

import java.time.Instant;
import java.util.UUID;

import jakarta.persistence.Column;
import jakarta.persistence.Entity;
import jakarta.persistence.EnumType;
import jakarta.persistence.Enumerated;
import jakarta.persistence.Id;
import jakarta.persistence.Table;

/** The person's decision on a suggestion. There is at most one: the table is unique on the suggestion. */
@Entity
@Table(name = "decision")
public class Decision {

	public enum Outcome {
		APPROVED, REJECTED
	}

	@Id
	private UUID id;

	@Column(name = "suggestion_id", nullable = false)
	private UUID suggestionId;

	@Enumerated(EnumType.STRING)
	@Column(nullable = false)
	private Outcome outcome;

	/** The GitHub login of the person who decided. */
	@Column(name = "decided_by", nullable = false)
	private String decidedBy;

	@Column(name = "decided_at", nullable = false)
	private Instant decidedAt;

	private String comment;

	protected Decision() {
		// for JPA
	}

	public static Decision of(UUID suggestionId, Outcome outcome, String decidedBy, Instant decidedAt, String comment) {
		Decision decision = new Decision();
		decision.id = UUID.randomUUID();
		decision.suggestionId = suggestionId;
		decision.outcome = outcome;
		decision.decidedBy = decidedBy;
		decision.decidedAt = decidedAt;
		decision.comment = comment;
		return decision;
	}

	public UUID getId() {
		return id;
	}

	public UUID getSuggestionId() {
		return suggestionId;
	}

	public Outcome getOutcome() {
		return outcome;
	}

	public String getDecidedBy() {
		return decidedBy;
	}

	public Instant getDecidedAt() {
		return decidedAt;
	}

	public String getComment() {
		return comment;
	}
}
