package cz.cvut.pmassistant.agent.triage;

import java.util.ArrayList;
import java.util.HashSet;
import java.util.List;
import java.util.Locale;
import java.util.Set;
import java.util.function.Supplier;

import cz.cvut.pmassistant.agent.FinalAnswerCheck;
import cz.cvut.pmassistant.tenant.labels.LabelRole;
import cz.cvut.pmassistant.tenant.labels.LabelSnapshot;
import cz.cvut.pmassistant.tenant.labels.LabelSnapshot.Entry;

/**
 * The domain check of a triage result (NFR7, the second line after the schema). The schema already guarantees
 * that a category or a priority is one of the repository's labels; this check covers what a schema cannot say:
 * topic labels are topic labels of this repository, the assignee is a person who can take the issue, the
 * evidence is real, nothing is listed twice, and every reason is there.
 * <p>
 * A result that fails is not turned into a proposal. The messages are written for the model: it reads them and
 * may answer once more.
 * <p>
 * Collaborators and issue numbers are fetched only when the result mentions them, and through suppliers, so a
 * check costs no extra GitHub calls when the tools have already loaded the same data into the run's cache.
 */
public final class TriageResultValidator {

	static final int MAX_JUSTIFICATION_LENGTH = 600;

	private final int targetIssue;
	private final LabelSnapshot labels;
	private final Supplier<Set<String>> collaborators;
	private final Supplier<Set<Integer>> knownIssues;

	/**
	 * @param collaborators the logins of the people who can be assigned, in lower case
	 * @param knownIssues   the numbers of the issues the tools could have shown to the model
	 */
	public TriageResultValidator(int targetIssue, LabelSnapshot labels, Supplier<Set<String>> collaborators,
			Supplier<Set<Integer>> knownIssues) {
		this.targetIssue = targetIssue;
		this.labels = labels;
		this.collaborators = collaborators;
		this.knownIssues = knownIssues;
	}

	/** The check in the form the agent loop takes. */
	public FinalAnswerCheck asCheck() {
		return (finalArguments, context) -> problems(TriageResult.parse(finalArguments));
	}

	/** What is wrong with the result, one sentence each; empty if it is acceptable. */
	public List<String> problems(TriageResult result) {
		List<String> problems = new ArrayList<>();
		if (result.issueNumber() != targetIssue) {
			problems.add("issue_number is " + result.issueNumber() + " but you are triaging issue #" + targetIssue);
		}
		checkSingle("category", result.category(), LabelRole.CATEGORY, labels.categories(), problems);
		checkSingle("priority", result.priority(), LabelRole.PRIORITY, labels.priorities(), problems);
		checkTopics(result, problems);
		checkAssignee(result, problems);
		checkEvidence(result, problems);
		checkReasons(result, problems);
		return problems;
	}

	/** A category or a priority: a label that has exactly this role in the repository. */
	private void checkSingle(String field, TriageResult.Choice choice, LabelRole role, List<Entry> allowed,
			List<String> problems) {
		if (choice == null) {
			return;
		}
		if (allowed.isEmpty()) {
			problems.add("this repository has no " + field + " labels, so leave " + field + " out");
		}
		else if (!has(choice.value(), role)) {
			problems.add(field + " '" + choice.value() + "' is not a " + field + " label of this repository (use one of: "
					+ names(allowed) + ")");
		}
	}

	private void checkTopics(TriageResult result, List<String> problems) {
		Set<String> seen = new HashSet<>();
		for (TriageResult.Choice choice : result.labels()) {
			String value = choice.value();
			if (!seen.add(lower(value))) {
				problems.add("label '" + value + "' is listed twice");
			}
			if (has(value, LabelRole.TOPIC)) {
				continue;
			}
			LabelRole role = labels.find(value).map(Entry::role).orElse(null);
			if (role == LabelRole.CATEGORY || role == LabelRole.PRIORITY) {
				problems.add("label '" + value + "' is a " + role.name().toLowerCase(Locale.ROOT)
						+ " label: give it in the " + role.name().toLowerCase(Locale.ROOT) + " field, not in labels");
			}
			else {
				problems.add("label '" + value + "' is not a topic label of this repository (use one of: "
						+ names(labels.topics()) + ")");
			}
		}
	}

	private void checkAssignee(TriageResult result, List<String> problems) {
		if (result.assignee() == null || result.assignee().value() == null) {
			return;
		}
		String login = result.assignee().value();
		if (!collaborators.get().contains(lower(login))) {
			problems.add("assignee '" + login + "' is not a collaborator of this repository; use a login from "
					+ "get_assignee_candidates, or null");
		}
	}

	private void checkEvidence(TriageResult result, List<String> problems) {
		if (result.evidenceIssueNumbers().isEmpty()) {
			return;
		}
		Set<Integer> known = knownIssues.get();
		Set<Integer> seen = new HashSet<>();
		for (int number : result.evidenceIssueNumbers()) {
			if (!seen.add(number)) {
				problems.add("evidence issue #" + number + " is listed twice");
			}
			else if (number == targetIssue) {
				problems.add("evidence cannot be the issue you are triaging (#" + number + ")");
			}
			else if (!known.contains(number)) {
				problems.add("evidence issue #" + number + " is not one of the issues the tools showed you; cite "
						+ "only issues you have seen");
			}
		}
	}

	private static void checkReasons(TriageResult result, List<String> problems) {
		reason("category", result.category(), problems);
		reason("priority", result.priority(), problems);
		reason("assignee", result.assignee(), problems);
		for (TriageResult.Choice label : result.labels()) {
			reason("label '" + label.value() + "'", label, problems);
		}
	}

	private static void reason(String what, TriageResult.Choice choice, List<String> problems) {
		if (choice == null) {
			return;
		}
		String text = choice.justification() == null ? "" : choice.justification().strip();
		if (text.isEmpty()) {
			problems.add("the reason for " + what + " is empty");
		}
		else if (text.length() > MAX_JUSTIFICATION_LENGTH) {
			problems.add("the reason for " + what + " is " + text.length() + " characters long; keep it under "
					+ MAX_JUSTIFICATION_LENGTH);
		}
	}

	/** Whether the repository has a label of this name and this role. Names are compared ignoring case. */
	private boolean has(String name, LabelRole role) {
		return name != null && labels.find(name).filter(entry -> entry.role() == role).isPresent();
	}

	private static String names(List<Entry> entries) {
		return entries.isEmpty() ? "none" : String.join(", ", entries.stream().map(Entry::name).toList());
	}

	private static String lower(String text) {
		return text == null ? "" : text.toLowerCase(Locale.ROOT);
	}
}
