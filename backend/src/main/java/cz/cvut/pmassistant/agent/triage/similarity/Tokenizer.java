package cz.cvut.pmassistant.agent.triage.similarity;

import java.util.ArrayList;
import java.util.List;
import java.util.Locale;
import java.util.Set;
import java.util.regex.Pattern;

/**
 * Turns the text of an issue into the words that count for similarity: lower case, letters and digits only, no
 * one-letter words and no common English words. There is no stemming; for a few hundred issues it is not worth
 * the surprises.
 */
final class Tokenizer {

	private static final Pattern NOT_A_WORD = Pattern.compile("[^\\p{L}\\p{N}]+");

	private static final Set<String> STOP_WORDS = Set.of("the", "and", "for", "are", "but", "not", "you", "all", "any",
			"can", "has", "have", "had", "was", "were", "will", "with", "this", "that", "from", "they", "their",
			"there", "then", "than", "when", "what", "which", "who", "how", "why", "into", "out", "its", "our",
			"also", "been", "being", "does", "did", "should", "would", "could", "get", "gets", "got", "just", "very",
			"while", "after", "before", "about", "some", "more", "most", "such", "only", "own", "same");

	private Tokenizer() {
	}

	/** The words of the text in order, repeats included (the index counts them). */
	static List<String> tokens(String text) {
		if (text == null || text.isBlank()) {
			return List.of();
		}
		List<String> tokens = new ArrayList<>();
		for (String word : NOT_A_WORD.split(text.toLowerCase(Locale.ROOT))) {
			if (word.length() >= 2 && !STOP_WORDS.contains(word)) {
				tokens.add(word);
			}
		}
		return tokens;
	}
}
