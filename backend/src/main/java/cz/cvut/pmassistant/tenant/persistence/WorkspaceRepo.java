package cz.cvut.pmassistant.tenant.persistence;

import java.time.Instant;
import java.util.UUID;

import cz.cvut.pmassistant.github.model.RepoRef;

import jakarta.persistence.Column;
import jakarta.persistence.Entity;
import jakarta.persistence.Id;
import jakarta.persistence.Table;

/**
 * A repository connected to a workspace. The numeric GitHub id is unique across all workspaces, so a
 * repository is in at most one of them; owner and name are a display cache.
 */
@Entity
@Table(name = "workspace_repository")
public class WorkspaceRepo {

	@Id
	private UUID id;

	@Column(name = "workspace_id", nullable = false)
	private UUID workspaceId;

	@Column(name = "github_repo_id", nullable = false, unique = true)
	private long githubRepoId;

	@Column(nullable = false)
	private String owner;

	@Column(nullable = false)
	private String name;

	@Column(name = "added_at", nullable = false)
	private Instant addedAt;

	@Column(name = "labels_synced_at")
	private Instant labelsSyncedAt;

	@Column(name = "labels_confirmed_at")
	private Instant labelsConfirmedAt;

	protected WorkspaceRepo() {
		// for JPA
	}

	public static WorkspaceRepo connect(UUID workspaceId, RepoRef repo, Instant now) {
		WorkspaceRepo entity = new WorkspaceRepo();
		entity.id = UUID.randomUUID();
		entity.workspaceId = workspaceId;
		entity.githubRepoId = repo.githubRepoId();
		entity.owner = repo.owner();
		entity.name = repo.name();
		entity.addedAt = now;
		return entity;
	}

	/** The labels were just loaded from GitHub. */
	public void markLabelsSynced(Instant now) {
		this.labelsSyncedAt = now;
	}

	/** The team lead confirmed the roles of the labels: agents may now work on this repository. */
	public void confirmLabels(Instant now) {
		this.labelsConfirmedAt = now;
	}

	/** The roles of the labels were changed, so the team lead has to confirm them again. */
	public void withdrawLabelConfirmation() {
		this.labelsConfirmedAt = null;
	}

	public RepoRef toRepoRef() {
		return new RepoRef(githubRepoId, owner, name);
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

	public String getOwner() {
		return owner;
	}

	public String getName() {
		return name;
	}

	public Instant getAddedAt() {
		return addedAt;
	}

	public Instant getLabelsSyncedAt() {
		return labelsSyncedAt;
	}

	public Instant getLabelsConfirmedAt() {
		return labelsConfirmedAt;
	}
}
