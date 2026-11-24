package cz.cvut.pmassistant.tenant;

import java.util.UUID;

/**
 * The workspace does not exist, is archived, or belongs to someone else. The three cases are deliberately the
 * same: the answer is 404 and never reveals that another user's workspace exists.
 */
public class WorkspaceNotFoundException extends RuntimeException {

	public WorkspaceNotFoundException(UUID workspaceId) {
		super("Workspace " + workspaceId + " not found");
	}

	protected WorkspaceNotFoundException(String message) {
		super(message);
	}
}
