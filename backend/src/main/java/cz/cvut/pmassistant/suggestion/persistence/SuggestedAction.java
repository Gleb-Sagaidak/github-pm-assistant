package cz.cvut.pmassistant.suggestion.persistence;

import java.util.UUID;

import org.hibernate.annotations.JdbcTypeCode;
import org.hibernate.type.SqlTypes;

import cz.cvut.pmassistant.suggestion.ActionType;

import jakarta.persistence.Column;
import jakarta.persistence.Entity;
import jakarta.persistence.EnumType;
import jakarta.persistence.Enumerated;
import jakarta.persistence.Id;
import jakarta.persistence.Table;
import tools.jackson.databind.JsonNode;

/** One change of a suggestion, numbered in the order it is applied. */
@Entity
@Table(name = "suggested_action")
public class SuggestedAction {

	@Id
	private UUID id;

	@Column(name = "suggestion_id", nullable = false)
	private UUID suggestionId;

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

	protected SuggestedAction() {
		// for JPA
	}

	public static SuggestedAction of(UUID suggestionId, int seq, ActionType type, int targetIssue, JsonNode params,
			String justification) {
		SuggestedAction action = new SuggestedAction();
		action.id = UUID.randomUUID();
		action.suggestionId = suggestionId;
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

	public UUID getSuggestionId() {
		return suggestionId;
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
