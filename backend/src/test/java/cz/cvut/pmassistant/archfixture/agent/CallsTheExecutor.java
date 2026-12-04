package cz.cvut.pmassistant.archfixture.agent;

import cz.cvut.pmassistant.suggestion.ActionExecutor;

/**
 * Deliberately breaks the rule that an agent knows nothing of the executor, so that {@code ArchitectureTest} can
 * show the rule catches it. It is never used and is left out of the real analysis.
 */
public class CallsTheExecutor {

	private ActionExecutor executor;

	ActionExecutor executor() {
		return executor;
	}
}
