package cz.cvut.pmassistant.suggestion.persistence;

import java.time.Instant;
import java.util.UUID;

import org.hibernate.annotations.JdbcTypeCode;
import org.hibernate.type.SqlTypes;

import cz.cvut.pmassistant.suggestion.SuggestionStatus;

import jakarta.persistence.Column;
import jakarta.persistence.Entity;
import jakarta.persistence.EnumType;
import jakarta.persistence.Enumerated;
import jakarta.persistence.Id;
import jakarta.persistence.Table;
import tools.jackson.databind.JsonNode;

/**
 * What a finished run asks to change in one issue. It has no setters: the status moves only through the
 * conditional updates of {@link SuggestionRepository}, so two requests cannot both win a transition.
 */
@Entity
@Table(name = "suggestion")
public class Suggestion {

	@Id
	private UUID id;

	@Column(name = "workspace_id", nullable = false)
	private UUID workspaceId;

	@Column(name = "github_repo_id", nullable = false)
	private long githubRepoId;

	@Column(name = "run_id", nullable = false)
	private UUID runId;

	@Column(nullable = false)
	private String agent;

	@Column(name = "issue_number", nullable = false)
	private int issueNumber;

	@Enumerated(EnumType.STRING)
	@Column(nullable = false)
	private SuggestionStatus status;

	/** The issue as the agent saw it before the run; the executor compares the issue with it before it writes. */
	@JdbcTypeCode(SqlTypes.JSON)
	@Column(nullable = false)
	private JsonNode snapshot;

	@Column(name = "snapshot_hash", nullable = false)
	private String snapshotHash;

	@JdbcTypeCode(SqlTypes.JSON)
	private JsonNode justification;

	/** The summary of a progress agent; empty for a triage. */
	@JdbcTypeCode(SqlTypes.JSON)
	private JsonNode report;

	@Column(name = "created_at", nullable = false)
	private Instant createdAt;

	@Column(name = "decided_at")
	private Instant decidedAt;

	@Column(name = "applied_at")
	private Instant appliedAt;

	protected Suggestion() {
		// for JPA
	}

	/** A suggestion that has just been made and waits for a decision. */
	public static Suggestion pending(UUID workspaceId, long githubRepoId, UUID runId, String agent, int issueNumber,
			JsonNode snapshot, String snapshotHash, JsonNode justification, JsonNode report, Instant createdAt) {
		Suggestion suggestion = new Suggestion();
		suggestion.id = UUID.randomUUID();
		suggestion.workspaceId = workspaceId;
		suggestion.githubRepoId = githubRepoId;
		suggestion.runId = runId;
		suggestion.agent = agent;
		suggestion.issueNumber = issueNumber;
		suggestion.status = SuggestionStatus.PENDING;
		suggestion.snapshot = snapshot;
		suggestion.snapshotHash = snapshotHash;
		suggestion.justification = justification;
		suggestion.report = report;
		suggestion.createdAt = createdAt;
		return suggestion;
	}

	public UUID getId() {
		return id;
	}

	public UUID getWorkspaceId() {
		return workspaceId;
	}

	public long getGithubRepoId() {
		return githubRepoId;
	}

	public UUID getRunId() {
		return runId;
	}

	public String getAgent() {
		return agent;
	}

	public int getIssueNumber() {
		return issueNumber;
	}

	public SuggestionStatus getStatus() {
		return status;
	}

	public JsonNode getSnapshot() {
		return snapshot;
	}

	public String getSnapshotHash() {
		return snapshotHash;
	}

	public JsonNode getJustification() {
		return justification;
	}

	public JsonNode getReport() {
		return report;
	}

	public Instant getCreatedAt() {
		return createdAt;
	}

	public Instant getDecidedAt() {
		return decidedAt;
	}

	public Instant getAppliedAt() {
		return appliedAt;
	}
}
