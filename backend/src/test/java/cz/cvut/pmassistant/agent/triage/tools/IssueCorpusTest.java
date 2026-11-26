package cz.cvut.pmassistant.agent.triage.tools;

import static cz.cvut.pmassistant.agent.triage.TriageTestSupport.NOW;
import static cz.cvut.pmassistant.agent.triage.TriageTestSupport.REPO;
import static cz.cvut.pmassistant.agent.triage.TriageTestSupport.context;
import static cz.cvut.pmassistant.agent.triage.TriageTestSupport.issue;
import static org.assertj.core.api.Assertions.assertThat;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.times;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.when;

import java.util.ArrayList;
import java.util.List;

import org.junit.jupiter.api.Test;

import cz.cvut.pmassistant.agent.RunContext;
import cz.cvut.pmassistant.github.GitHubReader;
import cz.cvut.pmassistant.github.model.Issue;
import cz.cvut.pmassistant.github.model.IssueStateFilter;

/** The issues a run compares with: a bounded window, read from GitHub once. */
class IssueCorpusTest {

	private final GitHubReader reader = mock(GitHubReader.class);
	private final RunContext context = context();

	@Test
	void theIssuesOfTheLastTwoYearsAreReadAndFoundByNumber() {
		when(reader.listIssues(REPO, IssueStateFilter.ALL, NOW.minus(IssueCorpus.WINDOW)))
				.thenReturn(List.of(issue(3, "Crash on login", ""), issue(1, "Dark mode", "")));

		IssueCorpus corpus = IssueCorpus.of(reader, REPO, context);

		assertThat(corpus.numbers()).containsExactlyInAnyOrder(1, 3);
		assertThat(corpus.byNumber(3)).hasValueSatisfying(found -> assertThat(found.title()).isEqualTo("Crash on login"));
		assertThat(corpus.byNumber(2)).isEmpty();
		assertThat(corpus.index().size()).isEqualTo(2);
	}

	@Test
	void onlyTheMostRecentlyUpdatedIssuesAreKept() {
		List<Issue> many = new ArrayList<>();
		for (int number = 1; number <= IssueCorpus.MAX_ISSUES + 5; number++) {
			many.add(issue(number, "Issue " + number, ""));
		}
		when(reader.listIssues(any(), any(), any())).thenReturn(many);

		IssueCorpus corpus = IssueCorpus.of(reader, REPO, context);

		assertThat(corpus.numbers()).hasSize(IssueCorpus.MAX_ISSUES).contains(1, IssueCorpus.MAX_ISSUES)
				.doesNotContain(IssueCorpus.MAX_ISSUES + 1);
		assertThat(corpus.issues().get(0).number()).as("most recently updated first").isEqualTo(1);
	}

	@Test
	void everyToolOfARunSeesTheSameCorpusAndGitHubIsAskedOnce() {
		when(reader.listIssues(any(), any(), any())).thenReturn(List.of(issue(1, "One", "")));

		IssueCorpus first = IssueCorpus.of(reader, REPO, context);
		IssueCorpus second = IssueCorpus.of(reader, REPO, context);

		assertThat(second).isSameAs(first);
		verify(reader, times(1)).listIssues(any(), any(), any());
	}

	@Test
	void aNewRunStartsWithAFreshCorpus() {
		when(reader.listIssues(any(), any(), any())).thenReturn(List.of(issue(1, "One", "")));

		IssueCorpus.of(reader, REPO, context());
		IssueCorpus.of(reader, REPO, context());

		verify(reader, times(2)).listIssues(any(), any(), any());
	}
}
