package cz.cvut.pmassistant.agent.triage;

import static cz.cvut.pmassistant.agent.triage.TriageTestSupport.NOW;
import static cz.cvut.pmassistant.agent.triage.TriageTestSupport.REPO;
import static cz.cvut.pmassistant.agent.triage.TriageTestSupport.issue;
import static org.assertj.core.api.Assertions.assertThat;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.when;

import java.util.ArrayList;
import java.util.List;

import org.junit.jupiter.api.Test;

import cz.cvut.pmassistant.github.GitHubReader;
import cz.cvut.pmassistant.github.model.Issue;
import cz.cvut.pmassistant.github.model.IssueStateFilter;

/** How often each label is used among the latest issues. */
class LabelUsageTest {

	private final GitHubReader reader = mock(GitHubReader.class);

	@Test
	void everyLabelIsCountedOncePerIssueIgnoringCase() {
		when(reader.listIssues(REPO, IssueStateFilter.ALL, NOW.minus(LabelUsage.WINDOW))).thenReturn(List.of(
				issue(1, "A", "", List.of("bug", "area: api"), List.of(), 0), issue(2, "B", "", List.of("Bug"), List.of(), 0),
				issue(3, "C", "", List.of(), List.of(), 0)));

		LabelUsage usage = LabelUsage.of(reader, REPO, NOW);

		assertThat(usage.sampleSize()).isEqualTo(3);
		assertThat(usage.uses("bug")).isEqualTo(2);
		assertThat(usage.uses("AREA: API")).isEqualTo(1);
		assertThat(usage.uses("never used")).isZero();
	}

	@Test
	void onlyTheLatestHundredIssuesAreLookedAt() {
		List<Issue> many = new ArrayList<>();
		for (int number = 1; number <= LabelUsage.SAMPLE + 20; number++) {
			many.add(issue(number, "Issue " + number, "", List.of(number <= LabelUsage.SAMPLE ? "recent" : "old"),
					List.of(), 0));
		}
		when(reader.listIssues(REPO, IssueStateFilter.ALL, NOW.minus(LabelUsage.WINDOW))).thenReturn(many);

		LabelUsage usage = LabelUsage.of(reader, REPO, NOW);

		assertThat(usage.sampleSize()).isEqualTo(LabelUsage.SAMPLE);
		assertThat(usage.uses("recent")).isEqualTo(LabelUsage.SAMPLE);
		assertThat(usage.uses("old")).isZero();
	}

	@Test
	void aRepositoryWithoutRecentIssuesHasNoUses() {
		when(reader.listIssues(REPO, IssueStateFilter.ALL, NOW.minus(LabelUsage.WINDOW))).thenReturn(List.of());

		LabelUsage usage = LabelUsage.of(reader, REPO, NOW);

		assertThat(usage.sampleSize()).isZero();
		assertThat(usage.uses("bug")).isZero();
	}
}
