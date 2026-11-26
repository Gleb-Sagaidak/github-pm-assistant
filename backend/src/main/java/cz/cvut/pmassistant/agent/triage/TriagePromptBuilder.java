package cz.cvut.pmassistant.agent.triage;

import java.io.IOException;
import java.io.InputStream;
import java.io.UncheckedIOException;
import java.nio.charset.StandardCharsets;
import java.time.LocalDate;
import java.util.List;
import java.util.stream.Collectors;

import cz.cvut.pmassistant.agent.UntrustedContent;
import cz.cvut.pmassistant.tenant.labels.LabelSnapshot;

/**
 * Writes what the triage model is told. The system prompt is a resource ({@code prompt/triage-system.md}) with the
 * meanings of the repository's own labels filled in (Colavito et al.: definitions help, examples do not). It
 * holds no date and no id, so it is the same for every run on a repository and a provider that caches prompt
 * prefixes can reuse it. What changes between runs, the date and the issue, goes into the first message.
 */
public final class TriagePromptBuilder {

	private static final String TEMPLATE = load("/prompt/triage-system.md");

	private TriagePromptBuilder() {
	}

	public static String systemPrompt(LabelSnapshot labels) {
		return TEMPLATE.replace("{{untrusted_note}}", UntrustedContent.PROMPT_NOTE)
				.replace("{{labels}}", describe(labels));
	}

	/** The first user message: the one thing the run is asked to do. */
	public static String firstMessage(TriageTarget target, LocalDate today) {
		return "Today is " + today + ". Triage issue #" + target.issueNumber() + " of "
				+ target.repo().fullName() + ". Start by reading it.";
	}

	/** The labels by role, each with its meaning; a role the repository has no labels for is left out. */
	private static String describe(LabelSnapshot labels) {
		StringBuilder text = new StringBuilder();
		section(text, "Categories (choose exactly one)", labels.categories());
		section(text, "Priorities (from the most urgent; choose exactly one)", labels.priorities());
		section(text, "Topics (choose any that fit)", labels.topics());
		if (text.isEmpty()) {
			return "The repository has no labels you may propose.";
		}
		return text.toString().stripTrailing();
	}

	private static void section(StringBuilder text, String heading, List<LabelSnapshot.Entry> entries) {
		if (entries.isEmpty()) {
			return;
		}
		text.append("### ").append(heading).append("\n\n");
		for (LabelSnapshot.Entry entry : entries) {
			text.append("- `").append(entry.name()).append('`');
			if (entry.definition() != null && !entry.definition().isBlank()) {
				text.append(": ").append(entry.definition().strip().replaceAll("\\s+", " "));
			}
			text.append('\n');
		}
		text.append('\n');
	}

	private static String load(String resource) {
		try (InputStream stream = TriagePromptBuilder.class.getResourceAsStream(resource)) {
			if (stream == null) {
				throw new IllegalStateException("Missing resource " + resource);
			}
			// A checkout on Windows may turn line ends into CRLF; the prompt must not depend on that.
			return new String(stream.readAllBytes(), StandardCharsets.UTF_8).replace("\r\n", "\n");
		}
		catch (IOException e) {
			throw new UncheckedIOException(e);
		}
	}
}
