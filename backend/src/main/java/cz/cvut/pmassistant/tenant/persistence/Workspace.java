package cz.cvut.pmassistant.tenant.persistence;

import java.time.Instant;
import java.util.UUID;

import jakarta.persistence.Column;
import jakarta.persistence.Entity;
import jakarta.persistence.Id;
import jakarta.persistence.Table;

/**
 * A team lead's workspace: one installation, its repositories (see {@link WorkspaceRepo}) and, optionally, one
 * Projects v2 board. It belongs to the user who created it; nobody else can see it.
 */
@Entity
@Table(name = "workspace")
public class Workspace {

	@Id
	private UUID id;

	@Column(nullable = false)
	private String name;

	@Column(name = "installation_id", nullable = false)
	private UUID installationId;

	@Column(name = "project_node_id")
	private String projectNodeId;

	@Column(name = "project_number")
	private Integer projectNumber;

	@Column(name = "owner_id", nullable = false)
	private UUID ownerId;

	@Column(name = "created_at", nullable = false)
	private Instant createdAt;

	@Column(name = "archived_at")
	private Instant archivedAt;

	protected Workspace() {
		// for JPA
	}

	/**
	 * @param projectNodeId the GraphQL node id of the board, or null for a workspace without a board
	 * @param projectNumber the number of the board in its account; null exactly when {@code projectNodeId} is
	 */
	public static Workspace create(String name, UUID installationId, String projectNodeId, Integer projectNumber,
			UUID ownerId, Instant now) {
		Workspace workspace = new Workspace();
		workspace.id = UUID.randomUUID();
		workspace.name = name;
		workspace.installationId = installationId;
		workspace.projectNodeId = projectNodeId;
		workspace.projectNumber = projectNumber;
		workspace.ownerId = ownerId;
		workspace.createdAt = now;
		return workspace;
	}

	public UUID getId() {
		return id;
	}

	public String getName() {
		return name;
	}

	public UUID getInstallationId() {
		return installationId;
	}

	public String getProjectNodeId() {
		return projectNodeId;
	}

	public Integer getProjectNumber() {
		return projectNumber;
	}

	public UUID getOwnerId() {
		return ownerId;
	}

	public Instant getCreatedAt() {
		return createdAt;
	}

	public Instant getArchivedAt() {
		return archivedAt;
	}
}
