package cz.cvut.pmassistant.proposal.persistence;

import java.time.Instant;
import java.util.UUID;

import jakarta.persistence.Column;
import jakarta.persistence.Entity;
import jakarta.persistence.EnumType;
import jakarta.persistence.Enumerated;
import jakarta.persistence.Id;
import jakarta.persistence.Table;

/** The person's decision on a proposal. There is at most one: the table is unique on the proposal. */
@Entity
@Table(name = "decision")
public class Decision {

	public enum Outcome {
		APPROVED, REJECTED
	}

	@Id
	private UUID id;

	@Column(name = "proposal_id", nullable = false)
	private UUID proposalId;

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

	public static Decision of(UUID proposalId, Outcome outcome, String decidedBy, Instant decidedAt, String comment) {
		Decision decision = new Decision();
		decision.id = UUID.randomUUID();
		decision.proposalId = proposalId;
		decision.outcome = outcome;
		decision.decidedBy = decidedBy;
		decision.decidedAt = decidedAt;
		decision.comment = comment;
		return decision;
	}

	public UUID getId() {
		return id;
	}

	public UUID getProposalId() {
		return proposalId;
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
