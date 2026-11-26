package cz.cvut.pmassistant.agent.run;

import java.util.UUID;

import cz.cvut.pmassistant.agent.FailureReason;

/**
 * The model gave no usable roles: it could not be reached, or it answered wrongly twice. Nothing was changed.
 * The run that recorded the attempt can be looked at by its id.
 */
public class RoleSuggestionFailedException extends RuntimeException {

	private final UUID runId;
	private final FailureReason reason;

	public RoleSuggestionFailedException(UUID runId, FailureReason reason, String detail) {
		super("The model did not give usable roles (" + reason + "): " + detail);
		this.runId = runId;
		this.reason = reason;
	}

	public UUID runId() {
		return runId;
	}

	public FailureReason reason() {
		return reason;
	}
}
