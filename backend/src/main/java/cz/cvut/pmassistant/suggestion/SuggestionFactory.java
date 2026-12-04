package cz.cvut.pmassistant.suggestion;

import java.time.Instant;
import java.util.ArrayList;
import java.util.List;
import java.util.UUID;

import cz.cvut.pmassistant.agent.triage.IssueSnapshot;
import cz.cvut.pmassistant.agent.triage.TriageAction;
import cz.cvut.pmassistant.agent.triage.TriageResult;
import cz.cvut.pmassistant.suggestion.persistence.Suggestion;
import cz.cvut.pmassistant.suggestion.persistence.SuggestedAction;

import tools.jackson.databind.json.JsonMapper;

/**
 * Turns the answer of a triage run into a suggestion and its actions. It only builds objects: what the answer asks
 * for in the issue is decided by {@code TriageActionPlanner}, and saving is the service's business.
 */
public final class SuggestionFactory {

	private static final JsonMapper JSON = JsonMapper.shared();

	private SuggestionFactory() {
	}

	/**
	 * A suggestion waiting for a decision. It keeps the snapshot of the issue as the agent saw it, with its hash, and
	 * the whole answer with the reasons, so the person who decides sees what the agent saw and why it suggests this.
	 */
	public static Suggestion suggestion(UUID workspaceId, String agent, long githubRepoId, int issueNumber, UUID runId,
			IssueSnapshot snapshot, TriageResult result, Instant now) {
		return Suggestion.pending(workspaceId, githubRepoId, runId, agent, issueNumber, JSON.valueToTree(snapshot),
				snapshot.hash(), JSON.valueToTree(result), null, now);
	}

	/** The actions in the order they will be applied, numbered from 1. */
	public static List<SuggestedAction> actions(UUID suggestionId, int issueNumber, List<TriageAction> planned) {
		List<SuggestedAction> actions = new ArrayList<>();
		for (TriageAction action : planned) {
			actions.add(SuggestedAction.of(suggestionId, actions.size() + 1, typeOf(action.type()), issueNumber,
					JSON.createObjectNode().put("value", action.value()), action.justification()));
		}
		return actions;
	}

	private static ActionType typeOf(TriageAction.Type type) {
		return switch (type) {
			case ADD_LABEL -> ActionType.ADD_LABEL;
			case REMOVE_LABEL -> ActionType.REMOVE_LABEL;
			case SET_ASSIGNEE -> ActionType.SET_ASSIGNEE;
		};
	}
}
