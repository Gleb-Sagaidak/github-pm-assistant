package cz.cvut.pmassistant.agent.triage;

import static cz.cvut.pmassistant.agent.triage.TriageTestSupport.categoriesOnly;
import static cz.cvut.pmassistant.agent.triage.TriageTestSupport.context;
import static cz.cvut.pmassistant.agent.triage.TriageTestSupport.json;
import static cz.cvut.pmassistant.agent.triage.TriageTestSupport.wordLabels;
import static org.assertj.core.api.Assertions.assertThat;

import java.util.List;
import java.util.Set;
import java.util.concurrent.atomic.AtomicInteger;

import org.junit.jupiter.api.Test;

import cz.cvut.pmassistant.agent.triage.TriageResult.Choice;
import cz.cvut.pmassistant.tenant.labels.LabelSnapshot;

/** One test per rule of the domain check. The result is built by hand, as the schema would have let it through. */
class TriageResultValidatorTest {

	private static final int TARGET = 12;

	private final AtomicInteger collaboratorLookups = new AtomicInteger();
	private final AtomicInteger issueLookups = new AtomicInteger();

	private TriageResultValidator validator(LabelSnapshot labels) {
		return new TriageResultValidator(TARGET, labels, () -> {
			collaboratorLookups.incrementAndGet();
			return Set.of("alice", "bob");
		}, () -> {
			issueLookups.incrementAndGet();
			return Set.of(4, 9, 12, 20);
		});
	}

	private static Choice choice(String value) {
		return new Choice(value, "Because the issue says so.");
	}

	/** A good result, which the tests then spoil in one place. */
	private static TriageResult good() {
		return new TriageResult(TARGET, choice("bug"), List.of(choice("area: backend")), choice("high"),
				choice("alice"), List.of(4, 9));
	}

	private List<String> problems(TriageResult result) {
		return validator(wordLabels()).problems(result);
	}

	@Test
	void aGoodResultHasNoProblems() {
		assertThat(problems(good())).isEmpty();
	}

	@Test
	void theIssueNumberMustBeTheOneBeingTriaged() {
		TriageResult wrong = new TriageResult(13, good().category(), good().labels(), good().priority(),
				good().assignee(), good().evidenceIssueNumbers());

		assertThat(problems(wrong)).singleElement().asString().contains("13", "#12");
	}

	@Test
	void aCategoryThatIsNotACategoryLabelIsRefusedWhateverItIsInTheRepository() {
		TriageResult notACategory = new TriageResult(TARGET, choice("high"), List.of(), choice("high"), null, List.of());
		TriageResult unknown = new TriageResult(TARGET, choice("defect"), List.of(), choice("high"), null, List.of());

		assertThat(problems(notACategory)).singleElement().asString().contains("category 'high'", "bug, feature");
		assertThat(problems(unknown)).singleElement().asString().contains("category 'defect'");
	}

	@Test
	void aPriorityThatIsNotAPriorityLabelIsRefused() {
		TriageResult wrong = new TriageResult(TARGET, choice("bug"), List.of(), choice("bug"), null, List.of());

		assertThat(problems(wrong)).singleElement().asString().contains("priority 'bug'", "high, low");
	}

	@Test
	void aCategoryOrPriorityIsRefusedWhenTheRepositoryHasNoSuchLabels() {
		TriageResult result = new TriageResult(TARGET, choice("bug"), List.of(), choice("high"), null, List.of());

		assertThat(validator(categoriesOnly()).problems(result)).singleElement().asString()
				.contains("no priority labels");
	}

	@Test
	void everyTopicMustBeATopicLabelAndLabelsOfOtherRolesAreSentToTheirOwnField() {
		TriageResult result = new TriageResult(TARGET, choice("bug"),
				List.of(choice("area: ui"), choice("feature"), choice("low")), choice("high"), null, List.of());

		List<String> problems = problems(result);

		assertThat(problems).hasSize(3);
		assertThat(problems.get(0)).contains("'area: ui' is not a topic label", "area: backend");
		assertThat(problems.get(1)).contains("'feature' is a category label", "category field");
		assertThat(problems.get(2)).contains("'low' is a priority label");
	}

	@Test
	void namesAreComparedIgnoringCaseBecauseGitHubDoes() {
		TriageResult result = new TriageResult(TARGET, choice("Bug"), List.of(choice("AREA: Backend")), choice("HIGH"),
				choice("Alice"), List.of());

		assertThat(problems(result)).isEmpty();
	}

	@Test
	void theAssigneeMustBeACollaboratorOrNull() {
		TriageResult stranger = new TriageResult(TARGET, choice("bug"), List.of(), choice("high"), choice("mallory"),
				List.of());
		TriageResult nobody = new TriageResult(TARGET, choice("bug"), List.of(), choice("high"),
				new Choice(null, "No one has worked on this area."), List.of());

		assertThat(problems(stranger)).singleElement().asString().contains("'mallory' is not a collaborator");
		assertThat(problems(nobody)).isEmpty();
	}

	@Test
	void theEvidenceMustBeIssuesTheToolsCouldHaveShownAndNotTheIssueItself() {
		TriageResult result = new TriageResult(TARGET, choice("bug"), List.of(), choice("high"), null,
				List.of(4, 99, TARGET));

		List<String> problems = problems(result);

		assertThat(problems).hasSize(2);
		assertThat(problems.get(0)).contains("#99", "not one of the issues");
		assertThat(problems.get(1)).contains("#12", "cannot be the issue");
	}

	@Test
	void nothingIsListedTwice() {
		TriageResult result = new TriageResult(TARGET, choice("bug"),
				List.of(choice("area: backend"), choice("Area: Backend")), choice("high"), null, List.of(4, 4));

		List<String> problems = problems(result);

		assertThat(problems).hasSize(2);
		assertThat(problems.get(0)).contains("listed twice");
		assertThat(problems.get(1)).contains("#4", "listed twice");
	}

	@Test
	void everyReasonMustBeThereAndNotTooLong() {
		TriageResult result = new TriageResult(TARGET, new Choice("bug", "  "),
				List.of(new Choice("area: backend", null)),
				new Choice("high", "x".repeat(TriageResultValidator.MAX_JUSTIFICATION_LENGTH + 1)), choice("alice"),
				List.of());

		List<String> problems = problems(result);

		assertThat(problems).hasSize(3);
		assertThat(problems.get(0)).contains("reason for category is empty");
		assertThat(problems.get(1)).contains("reason for priority", "601 characters");
		assertThat(problems.get(2)).contains("reason for label 'area: backend' is empty");
	}

	@Test
	void collaboratorsAndIssuesAreLookedUpOnlyWhenTheResultNeedsThem() {
		validator(wordLabels()).problems(new TriageResult(TARGET, choice("bug"), List.of(), choice("high"),
				new Choice(null, "Nobody fits."), List.of()));

		assertThat(collaboratorLookups).hasValue(0);
		assertThat(issueLookups).hasValue(0);

		validator(wordLabels()).problems(good());

		assertThat(collaboratorLookups).hasValue(1);
		assertThat(issueLookups).hasValue(1);
	}

	@Test
	void asACheckItReadsTheArgumentsOfTheTerminalCall() {
		var check = validator(wordLabels()).asCheck();

		assertThat(check.problems(json("""
				{"issue_number": 12, "category": {"value": "defect", "justification": "x"},
				 "labels": [], "priority": {"value": "high", "justification": "x"},
				 "assignee": {"value": null, "justification": "x"}, "evidence_issue_numbers": []}"""), context()))
				.singleElement().asString().contains("category 'defect'");
	}
}
