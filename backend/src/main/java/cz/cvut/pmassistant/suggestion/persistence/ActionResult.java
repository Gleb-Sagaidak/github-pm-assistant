package cz.cvut.pmassistant.suggestion.persistence;

import java.time.Instant;
import java.util.UUID;

import jakarta.persistence.Column;
import jakarta.persistence.Entity;
import jakarta.persistence.EnumType;
import jakarta.persistence.Enumerated;
import jakarta.persistence.Id;
import jakarta.persistence.Table;

/**
 * What happened to one action when the suggestion was executed. The table is unique on the action: an action
 * cannot be executed twice, even if the executor is started twice.
 */
@Entity
@Table(name = "action_result")
public class ActionResult {

	public enum Status {
		/** The change was made in GitHub. */
		APPLIED,
		/** The issue already looked as the action wants it, so nothing was sent. */
		SKIPPED,
		/** GitHub refused or the action could no longer be applied. */
		FAILED,
		/** The change was made and taken back because a later action failed. */
		REVERTED
	}

	@Id
	private UUID id;

	@Column(name = "action_id", nullable = false)
	private UUID actionId;

	@Enumerated(EnumType.STRING)
	@Column(nullable = false)
	private Status status;

	private String detail;

	/** The id GitHub gave the request, for finding it in GitHub's own logs. */
	@Column(name = "github_request_id")
	private String githubRequestId;

	@Column(name = "executed_at", nullable = false)
	private Instant executedAt;

	protected ActionResult() {
		// for JPA
	}

	public static ActionResult of(UUID actionId, Status status, String detail, String githubRequestId,
			Instant executedAt) {
		ActionResult result = new ActionResult();
		result.id = UUID.randomUUID();
		result.actionId = actionId;
		result.status = status;
		result.detail = detail;
		result.githubRequestId = githubRequestId;
		result.executedAt = executedAt;
		return result;
	}

	/** The change was taken back: the action stays on record, as applied once and then reverted. */
	public void markReverted(String detail) {
		this.status = Status.REVERTED;
		this.detail = detail;
	}

	public UUID getId() {
		return id;
	}

	public UUID getActionId() {
		return actionId;
	}

	public Status getStatus() {
		return status;
	}

	public String getDetail() {
		return detail;
	}

	public String getGithubRequestId() {
		return githubRequestId;
	}

	public Instant getExecutedAt() {
		return executedAt;
	}
}
