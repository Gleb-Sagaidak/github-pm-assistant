package cz.cvut.pmassistant.agent.triage;

import static cz.cvut.pmassistant.agent.triage.TriageTestSupport.issue;
import static cz.cvut.pmassistant.agent.triage.TriageTestSupport.wordLabels;
import static org.assertj.core.api.Assertions.assertThat;

import java.util.List;

import org.junit.jupiter.api.Test;

import cz.cvut.pmassistant.agent.triage.TriageAction.Type;
import cz.cvut.pmassistant.agent.triage.TriageResult.Choice;

/** What a triage result turns into on an issue that already has some labels and people. */
class TriageActionPlannerTest {

	private static Choice choice(String value) {
		return new Choice(value, "Reason for " + value);
	}

	private static TriageResult result(String category, String priority, List<String> topics, String assignee) {
		return new TriageResult(12, category == null ? null : choice(category), topics.stream().map(TriageActionPlannerTest::choice).toList(),
				priority == null ? null : choice(priority), new Choice(assignee, "Reason for the assignee"), List.of());
	}

	private static IssueSnapshot current(List<String> labels, List<String> assignees) {
		return IssueSnapshot.from(issue(12, "Crash", "Body", labels, assignees, 0));
	}

	private static List<String> described(List<TriageAction> actions) {
		return actions.stream().map(action -> action.type() + " " + action.value()).toList();
	}

	@Test
	void aBareIssueGetsEverythingTheResultAsksFor() {
		List<TriageAction> actions = TriageActionPlanner.plan(
				result("bug", "high", List.of("area: backend"), "alice"), current(List.of(), List.of()), wordLabels());

		assertThat(described(actions)).containsExactly("ADD_LABEL bug", "ADD_LABEL high", "ADD_LABEL area: backend",
				"SET_ASSIGNEE alice");
		assertThat(actions.get(0).justification()).isEqualTo("Reason for bug");
	}

	@Test
	void aCategoryIsReplacedByAddingTheNewOneAndRemovingTheOldOne() {
		List<TriageAction> actions = TriageActionPlanner.plan(result("bug", null, List.of(), null),
				current(List.of("feature"), List.of()), wordLabels());

		assertThat(described(actions)).containsExactly("ADD_LABEL bug", "REMOVE_LABEL feature");
		assertThat(actions.get(1).justification()).contains("Replaced by 'bug'");
	}

	@Test
	void aPriorityIsReplacedTheSameWayAndAnExistingCategoryStaysUntouched() {
		List<TriageAction> actions = TriageActionPlanner.plan(result("bug", "high", List.of(), null),
				current(List.of("bug", "low"), List.of()), wordLabels());

		assertThat(described(actions)).containsExactly("ADD_LABEL high", "REMOVE_LABEL low");
	}

	@Test
	void anExtraLabelOfTheSameRoleIsRemovedEvenWhenTheRightOneIsThere() {
		List<TriageAction> actions = TriageActionPlanner.plan(result("bug", null, List.of(), null),
				current(List.of("bug", "feature"), List.of()), wordLabels());

		assertThat(described(actions)).containsExactly("REMOVE_LABEL feature");
	}

	@Test
	void ignoredLabelsAndLabelsWithoutARoleAreNeverAddedOrRemoved() {
		List<TriageAction> actions = TriageActionPlanner.plan(result("bug", "high", List.of(), null),
				current(List.of("help wanted", "wontfix", "good first issue", "feature"), List.of()), wordLabels());

		assertThat(described(actions)).containsExactly("ADD_LABEL bug", "REMOVE_LABEL feature", "ADD_LABEL high");
	}

	@Test
	void whatIsAlreadyThereIsNotSuggestedAgainAndNamesAreComparedIgnoringCase() {
		List<TriageAction> actions = TriageActionPlanner.plan(
				result("bug", "high", List.of("area: backend"), "alice"),
				current(List.of("Bug", "HIGH", "Area: Backend"), List.of("Alice")), wordLabels());

		assertThat(actions).isEmpty();
	}

	@Test
	void noAssigneeInTheResultMeansNoAssignAction() {
		List<TriageAction> actions = TriageActionPlanner.plan(result("bug", "high", List.of(), null),
				current(List.of("bug", "high"), List.of()), wordLabels());

		assertThat(actions).isEmpty();
	}

	@Test
	void anAssigneeIsSuggestedEvenWhenSomeoneElseHasTheIssueSoThePersonDecides() {
		List<TriageAction> actions = TriageActionPlanner.plan(result(null, null, List.of(), "alice"),
				current(List.of(), List.of("bob")), wordLabels());

		assertThat(actions).singleElement().satisfies(action -> {
			assertThat(action.type()).isEqualTo(Type.SET_ASSIGNEE);
			assertThat(action.value()).isEqualTo("alice");
		});
	}

	@Test
	void theLabelIsAddedUnderTheNameTheRepositoryUses() {
		List<TriageAction> actions = TriageActionPlanner.plan(result("BUG", null, List.of(), null),
				current(List.of(), List.of()), wordLabels());

		assertThat(described(actions)).containsExactly("ADD_LABEL bug");
	}
}
