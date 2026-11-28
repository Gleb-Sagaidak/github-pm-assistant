package cz.cvut.pmassistant.proposal;

import static cz.cvut.pmassistant.agent.triage.TriageTestSupport.issue;
import static cz.cvut.pmassistant.agent.triage.TriageTestSupport.wordLabels;
import static org.assertj.core.api.Assertions.assertThat;

import java.time.Instant;
import java.util.List;
import java.util.UUID;

import org.junit.jupiter.api.Test;

import cz.cvut.pmassistant.agent.triage.IssueSnapshot;
import cz.cvut.pmassistant.agent.triage.TriageActionPlanner;
import cz.cvut.pmassistant.agent.triage.TriageResult;
import cz.cvut.pmassistant.agent.triage.TriageResult.Choice;
import cz.cvut.pmassistant.proposal.persistence.Proposal;
import cz.cvut.pmassistant.proposal.persistence.ProposedAction;

/** What a proposal keeps of a triage answer: the issue as the agent saw it, the reasons, and ordered actions. */
class ProposalFactoryTest {

	private static final UUID WORKSPACE = UUID.randomUUID();
	private static final UUID RUN = UUID.randomUUID();
	private static final Instant NOW = Instant.parse("2026-11-28T10:00:00Z");

	private final IssueSnapshot snapshot = IssueSnapshot.from(issue(12, "Crash", "Body", List.of("feature"), List.of(), 0));
	private final TriageResult result = new TriageResult(12, new Choice("bug", "It crashes"), List.of(), null,
			new Choice("alice", "She knows the code"), List.of(7));

	@Test
	void aProposalWaitsForADecisionAndKeepsTheSnapshotItsHashAndTheReasons() {
		Proposal proposal = ProposalFactory.proposal(WORKSPACE, "triage", 4242L, 12, RUN, snapshot, result, NOW);

		assertThat(proposal.getStatus()).isEqualTo(ProposalStatus.PENDING);
		assertThat(proposal.getWorkspaceId()).isEqualTo(WORKSPACE);
		assertThat(proposal.getRunId()).isEqualTo(RUN);
		assertThat(proposal.getGithubRepoId()).isEqualTo(4242L);
		assertThat(proposal.getIssueNumber()).isEqualTo(12);
		assertThat(proposal.getCreatedAt()).isEqualTo(NOW);
		assertThat(proposal.getSnapshotHash()).isEqualTo(snapshot.hash());
		assertThat(proposal.getSnapshot().get("title").asString()).isEqualTo("Crash");
		assertThat(proposal.getSnapshot().get("labels").get(0).asString()).isEqualTo("feature");
		assertThat(proposal.getJustification().get("category").get("justification").asString()).isEqualTo("It crashes");
		assertThat(proposal.getJustification().get("evidence_issue_numbers").get(0).asInt()).isEqualTo(7);
	}

	@Test
	void theActionsAreNumberedFromOneInTheOrderTheyArePlanned() {
		UUID proposalId = UUID.randomUUID();

		List<ProposedAction> actions = ProposalFactory.actions(proposalId, 12,
				TriageActionPlanner.plan(result, snapshot, wordLabels()));

		assertThat(actions).extracting(ProposedAction::getSeq).containsExactly(1, 2, 3);
		assertThat(actions).extracting(ProposedAction::getType).containsExactly(ActionType.ADD_LABEL,
				ActionType.REMOVE_LABEL, ActionType.SET_ASSIGNEE);
		assertThat(actions).extracting(action -> action.getParams().get("value").asString())
				.containsExactly("bug", "feature", "alice");
		assertThat(actions).allSatisfy(action -> {
			assertThat(action.getProposalId()).isEqualTo(proposalId);
			assertThat(action.getTargetIssue()).isEqualTo(12);
		});
		assertThat(actions.get(0).getJustification()).isEqualTo("It crashes");
	}
}
