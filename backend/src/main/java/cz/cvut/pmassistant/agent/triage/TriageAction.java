package cz.cvut.pmassistant.agent.triage;

import java.util.Objects;

/**
 * One change to an issue that a triage suggests. The suggestion stage turns these into actions a person approves
 * and an executor applies; nothing here touches GitHub.
 *
 * @param value         a label name, or the login of the assignee
 * @param justification why, in words the reviewer can read
 */
public record TriageAction(Type type, String value, String justification) {

	public enum Type {
		ADD_LABEL, REMOVE_LABEL, SET_ASSIGNEE
	}

	public TriageAction {
		Objects.requireNonNull(type, "type");
		Objects.requireNonNull(value, "value");
		Objects.requireNonNull(justification, "justification");
	}
}
