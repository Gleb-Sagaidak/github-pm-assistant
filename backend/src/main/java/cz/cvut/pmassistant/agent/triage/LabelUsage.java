package cz.cvut.pmassistant.agent.triage;

import java.time.Duration;
import java.time.Instant;
import java.util.Comparator;
import java.util.HashMap;
import java.util.List;
import java.util.Locale;
import java.util.Map;

import cz.cvut.pmassistant.github.GitHubReader;
import cz.cvut.pmassistant.github.model.Issue;
import cz.cvut.pmassistant.github.model.IssueStateFilter;
import cz.cvut.pmassistant.github.model.Label;
import cz.cvut.pmassistant.github.model.RepoRef;

/**
 * How often the labels of a repository are used: how many of its latest issues (up to {@value #SAMPLE}, of the
 * last 90 days) carry each one. A label that is on most issues is a different thing from one that nobody has used
 * since it was made, and the model that suggests roles for the labels is shown the difference.
 *
 * @param sampleSize how many issues were looked at
 */
public record LabelUsage(int sampleSize, Map<String, Integer> uses) {

	static final int SAMPLE = 100;
	static final Duration WINDOW = Duration.ofDays(90);

	public LabelUsage {
		uses = Map.copyOf(uses);
	}

	public static LabelUsage of(GitHubReader reader, RepoRef repo, Instant now) {
		List<Issue> latest = reader.listIssues(repo, IssueStateFilter.ALL, now.minus(WINDOW)).stream()
				.sorted(Comparator.comparing(Issue::updatedAt, Comparator.nullsFirst(Comparator.naturalOrder()))
						.reversed())
				.limit(SAMPLE).toList();
		Map<String, Integer> uses = new HashMap<>();
		for (Issue issue : latest) {
			for (Label label : issue.labels()) {
				uses.merge(label.name().toLowerCase(Locale.ROOT), 1, Integer::sum);
			}
		}
		return new LabelUsage(latest.size(), uses);
	}

	/** How many of the sampled issues carry the label; names are compared ignoring case, as GitHub does. */
	public int uses(String labelName) {
		return uses.getOrDefault(labelName.toLowerCase(Locale.ROOT), 0);
	}
}
