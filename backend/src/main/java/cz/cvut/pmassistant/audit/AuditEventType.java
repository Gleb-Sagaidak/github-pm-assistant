package cz.cvut.pmassistant.audit;

/** What kind of thing an audit event records. Stage 4 adds the proposal and execution events. */
public enum AuditEventType {

	/** A team lead created a workspace. */
	WORKSPACE_CREATED,

	/** A team lead confirmed which role each label of a repository has. */
	LABELS_CONFIRMED,

	/** An agent run was refused: quota used up, too many runs, or the installation is gone. */
	RUN_REJECTED,

	/** A model suggested roles for the labels of a repository; the team lead still has to confirm them. */
	LABEL_ROLES_SUGGESTED
}
