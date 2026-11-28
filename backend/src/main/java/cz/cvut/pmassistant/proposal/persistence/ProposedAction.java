package cz.cvut.pmassistant.proposal.persistence;

import java.util.UUID;

import org.hibernate.annotations.JdbcTypeCode;
import org.hibernate.type.SqlTypes;

import cz.cvut.pmassistant.proposal.ActionType;

import jakarta.persistence.Column;
import jakarta.persistence.Entity;
import jakarta.persistence.EnumType;
import jakarta.persistence.Enumerated;
import jakarta.persistence.Id;
import jakarta.persistence.Table;
import tools.jackson.databind.JsonNode;

/** One change of a proposal, numbered in the order it is applied. */
@Entity
@Table(name = "proposed_action")
public class ProposedAction {

	@Id
	private UUID id;

	@Column(name = "proposal_id", nullable = false)
	private UUID proposalId;

	@Column(nullable = false)
	private int seq;

	@Enumerated(EnumType.STRING)
	@Column(nullable = false)
	private ActionType type;

	@Column(name = "target_issue", nullable = false)
	private int targetIssue;

	/** What the change needs, such as {@code {"value": "bug"}}: a label name or the login of an assignee. */
	@JdbcTypeCode(SqlTypes.JSON)
	@Column(nullable = false)
	private JsonNode params;

	private String justification;

	protected ProposedAction() {
		// for JPA
	}

	public static ProposedAction of(UUID proposalId, int seq, ActionType type, int targetIssue, JsonNode params,
			String justification) {
		ProposedAction action = new ProposedAction();
		action.id = UUID.randomUUID();
		action.proposalId = proposalId;
		action.seq = seq;
		action.type = type;
		action.targetIssue = targetIssue;
		action.params = params;
		action.justification = justification;
		return action;
	}

	public UUID getId() {
		return id;
	}

	public UUID getProposalId() {
		return proposalId;
	}

	public int getSeq() {
		return seq;
	}

	public ActionType getType() {
		return type;
	}

	public int getTargetIssue() {
		return targetIssue;
	}

	public JsonNode getParams() {
		return params;
	}

	public String getJustification() {
		return justification;
	}
}
