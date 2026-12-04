package cz.cvut.pmassistant.suggestion;

/** What a suggested action does to an issue. A dependency between issues is added with the progress agent. */
public enum ActionType {
	ADD_LABEL,
	REMOVE_LABEL,
	SET_ASSIGNEE
}
