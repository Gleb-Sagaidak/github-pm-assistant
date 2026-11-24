package cz.cvut.pmassistant.tenant;

/**
 * The installation id is not among the installations GitHub shows to the signed-in user. The id may come from a
 * URL anyone can edit, so it is never trusted; this is the answer when someone tries a foreign one.
 */
public class InstallationNotAccessibleException extends RuntimeException {

	public InstallationNotAccessibleException(long githubInstallationId) {
		super("Installation " + githubInstallationId + " is not accessible to this user");
	}
}
