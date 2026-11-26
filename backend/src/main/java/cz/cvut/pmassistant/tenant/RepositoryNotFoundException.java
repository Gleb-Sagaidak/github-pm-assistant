package cz.cvut.pmassistant.tenant;

import java.util.UUID;

/**
 * The repository is not connected to this workspace. Like a foreign workspace it answers 404, so it never
 * shows whether the id belongs to somebody else.
 */
public class RepositoryNotFoundException extends WorkspaceNotFoundException {

	public RepositoryNotFoundException(UUID repositoryId) {
		super("Repository " + repositoryId + " not found in this workspace");
	}

	/** For a repository named by its numeric GitHub id, as the run API does. */
	public RepositoryNotFoundException(long githubRepoId) {
		super("Repository " + githubRepoId + " not found in this workspace");
	}
}
