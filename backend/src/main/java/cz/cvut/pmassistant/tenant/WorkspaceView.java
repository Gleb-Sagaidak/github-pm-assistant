package cz.cvut.pmassistant.tenant;

import java.time.Instant;
import java.util.List;
import java.util.UUID;

/**
 * A workspace as the API shows it to its owner.
 *
 * @param installationUsable false when the installation was removed or suspended: agents cannot run then
 * @param projectNumber      the number of the board, or null for a workspace without one
 */
public record WorkspaceView(UUID id, String name, long installationId, String accountLogin,
		boolean installationUsable, Integer projectNumber, List<RepositoryView> repositories, Instant createdAt) {

	/**
	 * @param id              the numeric GitHub id, which runs and suggestions use
	 * @param repositoryId    our id of the repository in this workspace, which the label endpoints use
	 * @param labelsConfirmed whether the team lead has confirmed the roles of the repository's labels
	 */
	public record RepositoryView(long id, UUID repositoryId, String owner, String name, boolean labelsConfirmed) {
	}
}
