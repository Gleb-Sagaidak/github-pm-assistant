package cz.cvut.pmassistant.tenant;

import java.util.List;
import java.util.UUID;

import cz.cvut.pmassistant.github.model.RepoRef;

/**
 * Published inside the transaction that creates a workspace. Whatever has to follow once the workspace is
 * committed, such as loading the labels of its repositories, listens to this event.
 *
 * @param installationId the numeric GitHub id of the installation the workspace works through
 */
public record WorkspaceCreated(UUID workspaceId, long installationId, List<RepoRef> repos) {
}
