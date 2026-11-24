package cz.cvut.pmassistant.tenant.labels;

/** How an agent may use a label of a repository. A label without a role is used like {@link #IGNORE}. */
public enum LabelRole {

	/** The kind of an issue (bug, feature, ...): exactly one per issue. */
	CATEGORY,

	/** The urgency of an issue, ordered by the rank of the label: at most one per issue. */
	PRIORITY,

	/** The area or component: any number per issue. */
	TOPIC,

	/** A label the agent neither sets nor removes (duplicate, wontfix, status labels, ...). */
	IGNORE
}
