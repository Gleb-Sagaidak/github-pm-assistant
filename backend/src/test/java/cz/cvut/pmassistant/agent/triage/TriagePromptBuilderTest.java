package cz.cvut.pmassistant.agent.triage;

import static cz.cvut.pmassistant.agent.triage.TriageTestSupport.TARGET;
import static cz.cvut.pmassistant.agent.triage.TriageTestSupport.categoriesOnly;
import static cz.cvut.pmassistant.agent.triage.TriageTestSupport.slashLabels;
import static cz.cvut.pmassistant.agent.triage.TriageTestSupport.wordLabels;
import static org.assertj.core.api.Assertions.assertThat;

import java.time.LocalDate;
import java.util.List;

import org.junit.jupiter.api.Test;

import cz.cvut.pmassistant.agent.UntrustedContent;
import cz.cvut.pmassistant.tenant.labels.LabelRole;
import cz.cvut.pmassistant.tenant.labels.LabelSnapshot;
import cz.cvut.pmassistant.tenant.labels.LabelSnapshot.Entry;

/** The prompt carries the meanings of the repository's labels and stays the same until the labels change. */
class TriagePromptBuilderTest {

	@Test
	void theSamePromptComesOutForTheSameLabelsWhateverTheirOrder() {
		LabelSnapshot reversed = new LabelSnapshot(wordLabels().labels().reversed());

		assertThat(TriagePromptBuilder.systemPrompt(wordLabels())).isEqualTo(TriagePromptBuilder.systemPrompt(wordLabels()))
				.isEqualTo(TriagePromptBuilder.systemPrompt(reversed));
	}

	@Test
	void thePromptHoldsNoDateAndNoIdSoItCanBeCachedByTheProvider() {
		String prompt = TriagePromptBuilder.systemPrompt(wordLabels());

		assertThat(prompt).doesNotContainPattern("\\d{4}-\\d{2}-\\d{2}")
				.doesNotContainPattern("[0-9a-f]{8}-[0-9a-f]{4}-[0-9a-f]{4}")
				.doesNotContain("{{");
	}

	@Test
	void theWarningAboutUntrustedTextIsThere() {
		assertThat(TriagePromptBuilder.systemPrompt(wordLabels())).contains(UntrustedContent.PROMPT_NOTE);
	}

	@Test
	void everyLabelIsListedWithItsMeaningAndPrioritiesStartWithTheMostUrgent() {
		String prompt = TriagePromptBuilder.systemPrompt(wordLabels());

		assertThat(prompt).contains("- `bug`: Something does not work as documented")
				.contains("- `high`: Blocks users, fix this sprint").contains("- `area: backend`");
		assertThat(prompt.indexOf("`high`")).isLessThan(prompt.indexOf("`low`"));
		assertThat(prompt.indexOf("### Categories")).isLessThan(prompt.indexOf("### Priorities"))
				.isLessThan(prompt.indexOf("### Topics"));
	}

	@Test
	void anotherRepositoryGetsItsOwnLabelsAndNothingOfTheFirst() {
		String prompt = TriagePromptBuilder.systemPrompt(slashLabels());

		assertThat(prompt).contains("- `type/bug`: A defect", "- `P1`: Production is down").doesNotContain("`feature`");
	}

	@Test
	void aRoleWithoutLabelsHasNoSection() {
		String prompt = TriagePromptBuilder.systemPrompt(categoriesOnly());

		assertThat(prompt).contains("### Categories").doesNotContain("### Priorities").doesNotContain("### Topics");
	}

	@Test
	void aMultiLineMeaningStaysOnOneLine() {
		LabelSnapshot labels = new LabelSnapshot(List.of(new Entry("bug", null, LabelRole.CATEGORY,
				"Something is broken.\n  It used to work.", null)));

		assertThat(TriagePromptBuilder.systemPrompt(labels)).contains("- `bug`: Something is broken. It used to work.");
	}

	@Test
	void theFirstMessageNamesTheDateTheRepositoryAndTheIssue() {
		String message = TriagePromptBuilder.firstMessage(TARGET, LocalDate.of(2026, 11, 25));

		assertThat(message).contains("2026-11-25", "#12", "cvut-team/pm");
		assertThat(TriagePromptBuilder.firstMessage(TARGET, LocalDate.of(2026, 11, 26))).isNotEqualTo(message);
	}
}
