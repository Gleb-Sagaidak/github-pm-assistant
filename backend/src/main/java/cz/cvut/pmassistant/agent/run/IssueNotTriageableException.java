package cz.cvut.pmassistant.agent.run;

/** The number does not name an issue that can be triaged. */
public class IssueNotTriageableException extends RuntimeException {

	public enum Reason {
		/** There is no such issue in the repository (answer 404). */
		NOT_FOUND,
		/** The number belongs to a pull request (answer 400). */
		PULL_REQUEST
	}

	private final Reason reason;

	public IssueNotTriageableException(Reason reason, String message) {
		super(message);
		this.reason = reason;
	}

	public Reason reason() {
		return reason;
	}
}
