package cz.cvut.pmassistant.agent.triage;

import java.util.Comparator;
import java.util.List;
import java.util.Locale;

import cz.cvut.pmassistant.github.model.Issue;
import cz.cvut.pmassistant.github.model.IssueState;
import cz.cvut.pmassistant.github.model.Label;
import cz.cvut.pmassistant.github.model.User;

/**
 * The state of an issue that a triage rests on: what it says and how it is labelled and assigned now. It is taken
 * before the run starts and kept with the run, so a later step can tell whether the issue changed while the
 * proposal waited for a decision. The lists are sorted, so two snapshots of the same state are equal.
 * <p>
 * Comments are not part of it: a new comment is no reason to call a proposal stale.
 */
public record IssueSnapshot(String title, String body, IssueState state, List<String> labels,
		List<String> assignees) {

	private static final Comparator<String> BY_NAME = Comparator.comparing((String name) -> name.toLowerCase(Locale.ROOT))
			.thenComparing(Comparator.naturalOrder());

	public IssueSnapshot {
		title = title == null ? "" : title;
		body = body == null ? "" : body;
		labels = labels.stream().sorted(BY_NAME).toList();
		assignees = assignees.stream().sorted(BY_NAME).toList();
	}

	public static IssueSnapshot from(Issue issue) {
		return new IssueSnapshot(issue.title(), issue.body(), issue.state(),
				issue.labels().stream().map(Label::name).toList(), issue.assignees().stream().map(User::login).toList());
	}

	/** Whether the issue has this label; GitHub does not tell label names apart by case, and neither does this. */
	public boolean hasLabel(String name) {
		return labels.stream().anyMatch(label -> label.equalsIgnoreCase(name));
	}

	public boolean hasAssignee(String login) {
		return assignees.stream().anyMatch(assignee -> assignee.equalsIgnoreCase(login));
	}
}
