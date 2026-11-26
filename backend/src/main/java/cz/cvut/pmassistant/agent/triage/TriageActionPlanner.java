package cz.cvut.pmassistant.agent.triage;

import java.util.ArrayList;
import java.util.List;

import cz.cvut.pmassistant.agent.triage.TriageAction.Type;
import cz.cvut.pmassistant.tenant.labels.LabelRole;
import cz.cvut.pmassistant.tenant.labels.LabelSnapshot;

/**
 * Turns a triage result into the changes it asks for, given what the issue looks like now. The rules keep an
 * agent from doing more than it was meant to:
 * <ul>
 * <li>a label is added only if the issue does not have it, and an assignee only if the issue is not assigned to
 * that person already, so there is nothing to do twice;</li>
 * <li>a label is removed only when it has the same role as the one that replaces it (another category for the
 * new category, another priority for the new priority);</li>
 * <li>labels without a role, ignored labels such as {@code help wanted} or {@code wontfix}, and any label the
 * team lead did not give a role are left alone, and no label is ever created.</li>
 * </ul>
 * A label is added before the one it replaces is removed, so the issue is never left without a category.
 */
public final class TriageActionPlanner {

	private TriageActionPlanner() {
	}

	public static List<TriageAction> plan(TriageResult result, IssueSnapshot current, LabelSnapshot labels) {
		List<TriageAction> actions = new ArrayList<>();
		replaceLabel(result.category(), LabelRole.CATEGORY, current, labels, actions);
		replaceLabel(result.priority(), LabelRole.PRIORITY, current, labels, actions);
		for (TriageResult.Choice topic : result.labels()) {
			addLabel(topic, current, labels, actions);
		}
		TriageResult.Choice assignee = result.assignee();
		if (assignee != null && assignee.value() != null && !current.hasAssignee(assignee.value())) {
			actions.add(new TriageAction(Type.SET_ASSIGNEE, assignee.value(), assignee.justification()));
		}
		return List.copyOf(actions);
	}

	/** The one label of a role the issue should carry: add it if missing, remove the others of that role. */
	private static void replaceLabel(TriageResult.Choice choice, LabelRole role, IssueSnapshot current,
			LabelSnapshot labels, List<TriageAction> actions) {
		if (choice == null) {
			return;
		}
		String wanted = labels.find(choice.value()).map(LabelSnapshot.Entry::name).orElse(choice.value());
		addLabel(choice, current, labels, actions);
		for (String present : current.labels()) {
			boolean sameRole = labels.find(present).filter(entry -> entry.role() == role).isPresent();
			if (sameRole && !present.equalsIgnoreCase(wanted)) {
				actions.add(new TriageAction(Type.REMOVE_LABEL, present,
						"Replaced by '" + wanted + "' (" + role.name().toLowerCase() + ")"));
			}
		}
	}

	private static void addLabel(TriageResult.Choice choice, IssueSnapshot current, LabelSnapshot labels,
			List<TriageAction> actions) {
		String name = labels.find(choice.value()).map(LabelSnapshot.Entry::name).orElse(choice.value());
		if (!current.hasLabel(name)) {
			actions.add(new TriageAction(Type.ADD_LABEL, name, choice.justification()));
		}
	}
}
