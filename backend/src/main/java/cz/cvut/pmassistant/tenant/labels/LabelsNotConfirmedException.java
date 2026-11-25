package cz.cvut.pmassistant.tenant.labels;

/** The team lead has not confirmed the roles of the labels of this repository, so no agent may work on it. The answer is 409. */
public class LabelsNotConfirmedException extends RuntimeException {

	public LabelsNotConfirmedException(String repository) {
		super("The label roles of " + repository + " are not confirmed yet: confirm them first");
	}
}
