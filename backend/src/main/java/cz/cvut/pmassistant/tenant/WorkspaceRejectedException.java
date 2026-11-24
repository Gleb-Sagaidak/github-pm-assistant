package cz.cvut.pmassistant.tenant;

import org.springframework.http.HttpStatus;

/** A request to create a workspace that the rules refuse. The reason decides the HTTP answer. */
public class WorkspaceRejectedException extends RuntimeException {

	/** Why a workspace cannot be created as asked. */
	public enum Reason {
		/** The repository is not visible to the user in this installation, or the user is not a maintainer. */
		REPOSITORY_NOT_PERMITTED(HttpStatus.FORBIDDEN),
		/** The repository already belongs to a workspace. */
		REPOSITORY_TAKEN(HttpStatus.CONFLICT),
		/** The installation was removed or suspended on GitHub. */
		INSTALLATION_UNUSABLE(HttpStatus.CONFLICT),
		/** The board does not exist, or the App cannot read it. */
		PROJECT_NOT_AVAILABLE(HttpStatus.BAD_REQUEST);

		private final HttpStatus status;

		Reason(HttpStatus status) {
			this.status = status;
		}

		public HttpStatus status() {
			return status;
		}
	}

	private final Reason reason;

	public WorkspaceRejectedException(Reason reason, String message) {
		super(message);
		this.reason = reason;
	}

	public Reason reason() {
		return reason;
	}
}
