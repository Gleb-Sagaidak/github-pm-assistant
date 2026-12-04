package cz.cvut.pmassistant.agent.triage;

import java.nio.charset.StandardCharsets;
import java.security.MessageDigest;
import java.security.NoSuchAlgorithmException;
import java.util.ArrayList;
import java.util.Comparator;
import java.util.HexFormat;
import java.util.List;
import java.util.Locale;

import cz.cvut.pmassistant.github.model.Issue;
import cz.cvut.pmassistant.github.model.IssueState;
import cz.cvut.pmassistant.github.model.Label;
import cz.cvut.pmassistant.github.model.User;

import tools.jackson.databind.json.JsonMapper;

/**
 * The state of an issue that a triage rests on: what it says and how it is labelled and assigned now. It is taken
 * before the run starts and kept with the run, so a later step can tell whether the issue changed while the
 * suggestion waited for a decision. The lists are sorted, so two snapshots of the same state are equal.
 * <p>
 * Comments are not part of it: a new comment is no reason to call a suggestion stale.
 */
public record IssueSnapshot(String title, String body, IssueState state, List<String> labels,
		List<String> assignees) {

	private static final JsonMapper MAPPER = JsonMapper.shared();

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

	/**
	 * A fingerprint of the snapshot: SHA-256 of its JSON, in lower-case hex. The fields come out in the order of
	 * the record and the lists are sorted, so equal snapshots have equal hashes. A suggestion keeps it, and the
	 * executor takes the issue's snapshot again before it writes and compares.
	 */
	public String hash() {
		try {
			byte[] digest = MessageDigest.getInstance("SHA-256")
					.digest(MAPPER.writeValueAsString(this).getBytes(StandardCharsets.UTF_8));
			return HexFormat.of().formatHex(digest);
		}
		catch (NoSuchAlgorithmException e) {
			throw new IllegalStateException("Every Java platform has SHA-256", e);
		}
	}

	/**
	 * Which parts of the issue are not the same as in {@code other}: any of {@code title}, {@code body},
	 * {@code state}, {@code labels} and {@code assignees}. Empty if the snapshots are equal.
	 */
	public List<String> differences(IssueSnapshot other) {
		List<String> differing = new ArrayList<>();
		if (!title.equals(other.title)) {
			differing.add("title");
		}
		if (!body.equals(other.body)) {
			differing.add("body");
		}
		if (state != other.state) {
			differing.add("state");
		}
		if (!labels.equals(other.labels)) {
			differing.add("labels");
		}
		if (!assignees.equals(other.assignees)) {
			differing.add("assignees");
		}
		return differing;
	}

	/** Whether the issue has this label; GitHub does not tell label names apart by case, and neither does this. */
	public boolean hasLabel(String name) {
		return labels.stream().anyMatch(label -> label.equalsIgnoreCase(name));
	}

	public boolean hasAssignee(String login) {
		return assignees.stream().anyMatch(assignee -> assignee.equalsIgnoreCase(login));
	}
}
