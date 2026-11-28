package cz.cvut.pmassistant.proposal;

import java.time.Instant;
import java.util.ArrayList;
import java.util.List;
import java.util.UUID;

import cz.cvut.pmassistant.agent.triage.IssueSnapshot;
import cz.cvut.pmassistant.agent.triage.TriageAction;
import cz.cvut.pmassistant.agent.triage.TriageResult;
import cz.cvut.pmassistant.proposal.persistence.Proposal;
import cz.cvut.pmassistant.proposal.persistence.ProposedAction;

import tools.jackson.databind.json.JsonMapper;

/**
 * Turns the answer of a triage run into a proposal and its actions. It only builds objects: what the answer asks
 * for in the issue is decided by {@code TriageActionPlanner}, and saving is the service's business.
 */
public final class ProposalFactory {

	private static final JsonMapper JSON = JsonMapper.shared();

	private ProposalFactory() {
	}

	/**
	 * A proposal waiting for a decision. It keeps the snapshot of the issue as the agent saw it, with its hash, and
	 * the whole answer with the reasons, so the person who decides sees what the agent saw and why it suggests this.
	 */
	public static Proposal proposal(UUID workspaceId, String agent, long githubRepoId, int issueNumber, UUID runId,
			IssueSnapshot snapshot, TriageResult result, Instant now) {
		return Proposal.pending(workspaceId, githubRepoId, runId, agent, issueNumber, JSON.valueToTree(snapshot),
				snapshot.hash(), JSON.valueToTree(result), null, now);
	}

	/** The actions in the order they will be applied, numbered from 1. */
	public static List<ProposedAction> actions(UUID proposalId, int issueNumber, List<TriageAction> planned) {
		List<ProposedAction> actions = new ArrayList<>();
		for (TriageAction action : planned) {
			actions.add(ProposedAction.of(proposalId, actions.size() + 1, typeOf(action.type()), issueNumber,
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
