package cz.cvut.pmassistant.tenant;

/**
 * The signed-in user's GitHub token is missing or expired (GitHub App user tokens live eight hours, and the
 * in-memory store is emptied by a restart). The answer to the client is 401: sign in again.
 */
public class UserTokenUnavailableException extends RuntimeException {

	public UserTokenUnavailableException(String message) {
		super(message);
	}
}
