package cz.cvut.pmassistant.tenant.labels;

/** The roles the team lead sent cannot be applied; nothing was changed. The answer is 400. */
public class LabelRolesInvalidException extends RuntimeException {

	public LabelRolesInvalidException(String message) {
		super(message);
	}
}
