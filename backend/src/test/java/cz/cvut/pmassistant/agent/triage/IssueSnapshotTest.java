package cz.cvut.pmassistant.agent.triage;

import static cz.cvut.pmassistant.agent.triage.TriageTestSupport.closed;
import static cz.cvut.pmassistant.agent.triage.TriageTestSupport.issue;
import static org.assertj.core.api.Assertions.assertThat;

import java.util.List;

import org.junit.jupiter.api.Test;

import cz.cvut.pmassistant.github.model.IssueState;

/** Two snapshots of the same state of an issue are equal, whatever order GitHub listed things in. */
class IssueSnapshotTest {

	@Test
	void labelsAndAssigneesAreSortedSoTheOrderGitHubUsesDoesNotMatter() {
		IssueSnapshot one = IssueSnapshot.from(issue(12, "Crash", "Body", List.of("bug", "Area: ui", "area: backend"),
				List.of("bob", "alice"), 3));
		IssueSnapshot other = IssueSnapshot.from(issue(12, "Crash", "Body", List.of("area: backend", "bug", "Area: ui"),
				List.of("alice", "bob"), 9));

		assertThat(one).isEqualTo(other);
		assertThat(one.labels()).containsExactly("area: backend", "Area: ui", "bug");
		assertThat(one.assignees()).containsExactly("alice", "bob");
		assertThat(one.state()).isEqualTo(IssueState.OPEN);
	}

	@Test
	void aChangedTitleLabelOrAssigneeMakesADifferentSnapshot() {
		IssueSnapshot base = IssueSnapshot.from(issue(12, "Crash", "Body", List.of("bug"), List.of("alice"), 0));

		assertThat(IssueSnapshot.from(issue(12, "Crash!", "Body", List.of("bug"), List.of("alice"), 0))).isNotEqualTo(base);
		assertThat(IssueSnapshot.from(issue(12, "Crash", "Body", List.of(), List.of("alice"), 0))).isNotEqualTo(base);
		assertThat(IssueSnapshot.from(issue(12, "Crash", "Body", List.of("bug"), List.of(), 0))).isNotEqualTo(base);
	}

	@Test
	void theHashIsTheSameForTheSameStateAndIgnoresTheOrderOfLabelsAndComments() {
		IssueSnapshot one = IssueSnapshot.from(issue(12, "Crash", "Body", List.of("bug", "area: backend"),
				List.of("bob", "alice"), 0));
		IssueSnapshot other = IssueSnapshot.from(issue(12, "Crash", "Body", List.of("area: backend", "bug"),
				List.of("alice", "bob"), 25));

		assertThat(one.hash()).isEqualTo(other.hash()).matches("[0-9a-f]{64}");
	}

	@Test
	void theHashChangesWithTheTitleTheBodyTheLabelsTheAssigneesAndTheState() {
		IssueSnapshot base = IssueSnapshot.from(issue(12, "Crash", "Body", List.of("bug"), List.of("alice"), 0));

		assertThat(IssueSnapshot.from(issue(12, "Crash!", "Body", List.of("bug"), List.of("alice"), 0)).hash())
				.isNotEqualTo(base.hash());
		assertThat(IssueSnapshot.from(issue(12, "Crash", "Body 2", List.of("bug"), List.of("alice"), 0)).hash())
				.isNotEqualTo(base.hash());
		assertThat(IssueSnapshot.from(issue(12, "Crash", "Body", List.of("bug", "feature"), List.of("alice"), 0)).hash())
				.isNotEqualTo(base.hash());
		assertThat(IssueSnapshot.from(issue(12, "Crash", "Body", List.of("bug"), List.of(), 0)).hash())
				.isNotEqualTo(base.hash());
		assertThat(IssueSnapshot.from(closed(issue(12, "Crash", "Body", List.of("bug"), List.of("alice"), 0))).hash())
				.isNotEqualTo(base.hash());
	}

	@Test
	void theDifferencesNameEveryPartThatIsNotTheSame() {
		IssueSnapshot base = IssueSnapshot.from(issue(12, "Crash", "Body", List.of("bug"), List.of("alice"), 0));

		assertThat(base.differences(IssueSnapshot.from(issue(12, "Crash", "Body", List.of("bug"), List.of("alice"), 5))))
				.isEmpty();
		assertThat(base.differences(IssueSnapshot.from(closed(issue(12, "Crash!", "Body 2", List.of("bug", "x"),
				List.of(), 0))))).containsExactly("title", "body", "state", "labels", "assignees");
	}

	@Test
	void labelsAndPeopleAreFoundIgnoringCaseAndAMissingBodyIsEmpty() {
		IssueSnapshot snapshot = IssueSnapshot.from(issue(12, "Crash", null, List.of("Bug"), List.of("Alice"), 0));

		assertThat(snapshot.body()).isEmpty();
		assertThat(snapshot.hasLabel("bug")).isTrue();
		assertThat(snapshot.hasLabel("feature")).isFalse();
		assertThat(snapshot.hasAssignee("alice")).isTrue();
	}
}
