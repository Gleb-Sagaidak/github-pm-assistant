package cz.cvut.pmassistant.tenant.labels;

import java.time.Instant;
import java.util.Objects;
import java.util.UUID;

import cz.cvut.pmassistant.github.model.Label;

import jakarta.persistence.Column;
import jakarta.persistence.Entity;
import jakarta.persistence.EnumType;
import jakarta.persistence.Enumerated;
import jakarta.persistence.Id;
import jakarta.persistence.Table;

/**
 * A label of one connected repository: what GitHub says about it (a cache) and what role the team lead gave it.
 * Identified by GitHub's numeric label id, so a rename changes {@code name} and nothing else.
 */
@Entity
@Table(name = "repository_label")
public class RepositoryLabel {

	@Id
	private UUID id;

	@Column(name = "workspace_repository_id", nullable = false)
	private UUID workspaceRepositoryId;

	@Column(name = "github_label_id", nullable = false)
	private long githubLabelId;

	@Column(nullable = false)
	private String name;

	private String color;

	private String description;

	@Enumerated(EnumType.STRING)
	private LabelRole role;

	@Enumerated(EnumType.STRING)
	@Column(name = "role_source")
	private RoleSource roleSource;

	private String definition;

	@Column(name = "priority_rank")
	private Integer priorityRank;

	@Column(name = "synced_at", nullable = false)
	private Instant syncedAt;

	@Column(name = "removed_at")
	private Instant removedAt;

	protected RepositoryLabel() {
		// for JPA
	}

	/** A label seen for the first time: it has no role until somebody gives it one. */
	public static RepositoryLabel seen(UUID workspaceRepositoryId, Label label, Instant now) {
		RepositoryLabel entity = new RepositoryLabel();
		entity.id = UUID.randomUUID();
		entity.workspaceRepositoryId = workspaceRepositoryId;
		entity.githubLabelId = label.id();
		entity.name = label.name();
		entity.color = label.color();
		entity.description = label.description();
		entity.syncedAt = now;
		return entity;
	}

	/**
	 * Takes over what GitHub says now. A label that had vanished and is back is no longer removed.
	 *
	 * @return whether anything changed (the sync time alone does not count)
	 */
	public boolean refresh(Label label, Instant now) {
		boolean changed = !Objects.equals(name, label.name()) || !Objects.equals(color, label.color())
				|| !Objects.equals(description, label.description()) || removedAt != null;
		this.name = label.name();
		this.color = label.color();
		this.description = label.description();
		this.removedAt = null;
		this.syncedAt = now;
		return changed;
	}

	/** GitHub no longer has this label: it stays on record but is not offered any more. */
	public void markRemoved(Instant now) {
		this.removedAt = now;
		this.syncedAt = now;
	}

	/** Gives the label its role, replacing the earlier one. */
	public void assign(LabelRole role, RoleSource source, String definition, Integer priorityRank) {
		this.role = role;
		this.roleSource = source;
		this.definition = definition;
		this.priorityRank = priorityRank;
	}

	public boolean isRemoved() {
		return removedAt != null;
	}

	public UUID getId() {
		return id;
	}

	public UUID getWorkspaceRepositoryId() {
		return workspaceRepositoryId;
	}

	public long getGithubLabelId() {
		return githubLabelId;
	}

	public String getName() {
		return name;
	}

	public String getColor() {
		return color;
	}

	public String getDescription() {
		return description;
	}

	public LabelRole getRole() {
		return role;
	}

	public RoleSource getRoleSource() {
		return roleSource;
	}

	public String getDefinition() {
		return definition;
	}

	public Integer getPriorityRank() {
		return priorityRank;
	}

	public Instant getSyncedAt() {
		return syncedAt;
	}

	public Instant getRemovedAt() {
		return removedAt;
	}
}
