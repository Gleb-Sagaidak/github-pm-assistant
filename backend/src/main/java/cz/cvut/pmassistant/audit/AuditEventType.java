package cz.cvut.pmassistant.audit;

/** What kind of thing an audit event records. Stage 4 adds the run, suggestion and execution events. */
public enum AuditEventType {

	/** A team lead created a workspace. */
	WORKSPACE_CREATED,

	/** A team lead confirmed which role each label of a repository has. */
	LABELS_CONFIRMED,

	/** An agent run was refused: quota used up, too many runs, or the installation is gone. */
	RUN_REJECTED,

	/** A model suggested roles for the labels of a repository; the team lead still has to confirm them. */
	LABEL_ROLES_SUGGESTED,

	/** The loop of an agent run began. */
	RUN_STARTED,

	/** A run ended with a valid answer. */
	RUN_COMPLETED,

	/** A run ended without one: a limit, an invalid answer, an unreachable model or a bug. */
	RUN_FAILED,

	/** The agent called a tool; the full result is kept with the steps of the run. */
	TOOL_CALLED,

	/** The final answer of an agent was rejected by the schema or the domain check. */
	OUTPUT_INVALID,

	/** An external service, the model or GitHub, could not be used. */
	EXTERNAL_API_ERROR,

	/** A run turned into a suggestion that waits for a decision. */
	SUGGESTION_CREATED,

	/** A run found nothing to change: the issue already looks as the agent would have it. */
	NO_ACTIONS_NEEDED,

	/** A person approved a suggestion. */
	DECISION_APPROVED,

	/** A person rejected a suggestion. */
	DECISION_REJECTED,

	/** A person tried to decide on a suggestion and was refused: the role on the repository was not enough. */
	DECISION_DENIED,

	/** One action of an approved suggestion was carried out in GitHub. */
	ACTION_APPLIED,

	/** One action was not needed: the issue already looked as the action wants it. */
	ACTION_SKIPPED,

	/** One action could not be carried out; the suggestion fails with it. */
	ACTION_FAILED,

	/** An action that had been carried out was taken back because a later one failed. */
	ACTION_REVERTED,

	/** The issue changed after the agent looked at it, so the approved suggestion was not carried out. */
	SUGGESTION_STALE,

	/** Every action of an approved suggestion went through. */
	SUGGESTION_APPLIED,

	/** An approved suggestion could not be carried out, for a reason that has no event of its own. */
	SUGGESTION_FAILED
}
