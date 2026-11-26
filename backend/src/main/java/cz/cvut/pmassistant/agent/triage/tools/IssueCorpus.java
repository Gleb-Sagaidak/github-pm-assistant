package cz.cvut.pmassistant.agent.triage.tools;

import java.time.Duration;
import java.util.Comparator;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.Optional;
import java.util.Set;

import cz.cvut.pmassistant.agent.RunContext;
import cz.cvut.pmassistant.agent.triage.similarity.TfIdfIndex;
import cz.cvut.pmassistant.github.GitHubReader;
import cz.cvut.pmassistant.github.model.Issue;
import cz.cvut.pmassistant.github.model.IssueStateFilter;
import cz.cvut.pmassistant.github.model.RepoRef;

/**
 * The issues of the repository that a triage run can compare with: every issue updated in the last two years, at
 * most the {@value #MAX_ISSUES} most recently updated. They are read once per run and kept, with the search index
 * built over them, in the run's cache, so the search tool, the assignee statistics and the check of the final
 * answer all see the same issues and GitHub is asked once.
 * <p>
 * The limit keeps a run cheap on a large repository; older issues are not found by the search. That is a known
 * limitation, not an error.
 */
public final class IssueCorpus {

	static final int MAX_ISSUES = 1000;
	static final Duration WINDOW = Duration.ofDays(730);

	private final Map<Integer, Issue> byNumber = new LinkedHashMap<>();
	private final TfIdfIndex index;

	private IssueCorpus(List<Issue> issues) {
		issues.forEach(issue -> byNumber.put(issue.number(), issue));
		this.index = new TfIdfIndex(issues.stream()
				.map(issue -> TfIdfIndex.Document.of(issue.number(), issue.title(), issue.body())).toList());
	}

	/** The corpus of this run: loaded on first use, then the same object for every tool. */
	public static IssueCorpus of(GitHubReader reader, RepoRef repo, RunContext context) {
		// The whole corpus is the cached value (the loader gets the raw reader: a loader must not use the cache itself).
		return context.cache().get(List.of("issueCorpus", repo.githubRepoId()), () -> new IssueCorpus(newest(
				reader.listIssues(repo, IssueStateFilter.ALL, context.clock().instant().minus(WINDOW)))));
	}

	private static List<Issue> newest(List<Issue> issues) {
		return issues.stream().sorted(Comparator.comparing(Issue::updatedAt, Comparator.nullsFirst(Comparator.naturalOrder()))
				.reversed()).limit(MAX_ISSUES).toList();
	}

	/** Most recently updated first. */
	public List<Issue> issues() {
		return List.copyOf(byNumber.values());
	}

	public Optional<Issue> byNumber(int number) {
		return Optional.ofNullable(byNumber.get(number));
	}

	public Set<Integer> numbers() {
		return Set.copyOf(byNumber.keySet());
	}

	public TfIdfIndex index() {
		return index;
	}
}
