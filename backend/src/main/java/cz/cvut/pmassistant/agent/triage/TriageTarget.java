package cz.cvut.pmassistant.agent.triage;

import java.util.Objects;

import cz.cvut.pmassistant.github.model.RepoRef;

/** The one issue a triage run is about. Its tools work on this repository and no other. */
public record TriageTarget(RepoRef repo, int issueNumber) {

	public TriageTarget {
		Objects.requireNonNull(repo, "repo");
		if (issueNumber <= 0) {
			throw new IllegalArgumentException("An issue number is positive: " + issueNumber);
		}
	}
}
