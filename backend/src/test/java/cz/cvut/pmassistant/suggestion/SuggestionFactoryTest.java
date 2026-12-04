package cz.cvut.pmassistant.suggestion;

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
import cz.cvut.pmassistant.suggestion.persistence.Suggestion;
import cz.cvut.pmassistant.suggestion.persistence.SuggestedAction;

/** What a suggestion keeps of a triage answer: the issue as the agent saw it, the reasons, and ordered actions. */
class SuggestionFactoryTest {

	private static final UUID WORKSPACE = UUID.randomUUID();
	private static final UUID RUN = UUID.randomUUID();
	private static final Instant NOW = Instant.parse("2026-11-28T10:00:00Z");

	private final IssueSnapshot snapshot = IssueSnapshot.from(issue(12, "Crash", "Body", List.of("feature"), List.of(), 0));
	private final TriageResult result = new TriageResult(12, new Choice("bug", "It crashes"), List.of(), null,
			new Choice("alice", "She knows the code"), List.of(7));

	@Test
	void aSuggestionWaitsForADecisionAndKeepsTheSnapshotItsHashAndTheReasons() {
		Suggestion suggestion = SuggestionFactory.suggestion(WORKSPACE, "triage", 4242L, 12, RUN, snapshot, result, NOW);

		assertThat(suggestion.getStatus()).isEqualTo(SuggestionStatus.PENDING);
		assertThat(suggestion.getWorkspaceId()).isEqualTo(WORKSPACE);
		assertThat(suggestion.getRunId()).isEqualTo(RUN);
		assertThat(suggestion.getGithubRepoId()).isEqualTo(4242L);
		assertThat(suggestion.getIssueNumber()).isEqualTo(12);
		assertThat(suggestion.getCreatedAt()).isEqualTo(NOW);
		assertThat(suggestion.getSnapshotHash()).isEqualTo(snapshot.hash());
		assertThat(suggestion.getSnapshot().get("title").asString()).isEqualTo("Crash");
		assertThat(suggestion.getSnapshot().get("labels").get(0).asString()).isEqualTo("feature");
		assertThat(suggestion.getJustification().get("category").get("justification").asString()).isEqualTo("It crashes");
		assertThat(suggestion.getJustification().get("evidence_issue_numbers").get(0).asInt()).isEqualTo(7);
	}

	@Test
	void theActionsAreNumberedFromOneInTheOrderTheyArePlanned() {
		UUID suggestionId = UUID.randomUUID();

		List<SuggestedAction> actions = SuggestionFactory.actions(suggestionId, 12,
				TriageActionPlanner.plan(result, snapshot, wordLabels()));

		assertThat(actions).extracting(SuggestedAction::getSeq).containsExactly(1, 2, 3);
		assertThat(actions).extracting(SuggestedAction::getType).containsExactly(ActionType.ADD_LABEL,
				ActionType.REMOVE_LABEL, ActionType.SET_ASSIGNEE);
		assertThat(actions).extracting(action -> action.getParams().get("value").asString())
				.containsExactly("bug", "feature", "alice");
		assertThat(actions).allSatisfy(action -> {
			assertThat(action.getSuggestionId()).isEqualTo(suggestionId);
			assertThat(action.getTargetIssue()).isEqualTo(12);
		});
		assertThat(actions.get(0).getJustification()).isEqualTo("It crashes");
	}
}
