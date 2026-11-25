package cz.cvut.pmassistant.agent.triage.similarity;

import static org.assertj.core.api.Assertions.assertThat;

import java.util.List;
import java.util.Set;

import org.junit.jupiter.api.Test;

import cz.cvut.pmassistant.agent.triage.similarity.TfIdfIndex.Document;
import cz.cvut.pmassistant.agent.triage.similarity.TfIdfIndex.Hit;

/** The ranking on a tiny corpus, where the right order can be worked out by hand. */
class TfIdfIndexTest {

	private static final Set<Integer> NONE = Set.of();

	private static List<Integer> ids(List<Hit> hits) {
		return hits.stream().map(Hit::id).toList();
	}

	private final TfIdfIndex index = new TfIdfIndex(List.of(
			Document.of(1, "Login button crash after password reset on mobile", ""),
			Document.of(2, "Dark mode for the settings page", "Users ask for a dark theme."),
			Document.of(3, "Crash on login with empty password", ""),
			Document.of(4, "Typo in README", "Fix the spelling of installation.")));

	@Test
	void theTokenizerKeepsLowerCaseWordsAndDropsNoise() {
		assertThat(Tokenizer.tokens("The Login-page CRASHES, with 2 errors (NPE)!"))
				.containsExactly("login", "page", "crashes", "errors", "npe");
		assertThat(Tokenizer.tokens("  ")).isEmpty();
		assertThat(Tokenizer.tokens(null)).isEmpty();
	}

	@Test
	void documentsAreRankedByTheWordsTheyShareWithTheQuery() {
		List<Hit> hits = index.search("login crash", 10, NONE);

		assertThat(ids(hits)).as("the shorter document says the same in fewer words").containsExactly(3, 1);
		assertThat(hits.get(0).score()).isGreaterThan(hits.get(1).score()).isLessThanOrEqualTo(1.0);
	}

	@Test
	void documentsWithNoWordInCommonAreNotReturned() {
		assertThat(ids(index.search("dark theme", 10, NONE))).containsExactly(2);
		assertThat(index.search("kubernetes", 10, NONE)).isEmpty();
	}

	@Test
	void aWordThatManyDocumentsHaveCountsForLessThanARareOne() {
		TfIdfIndex corpus = new TfIdfIndex(List.of(
				Document.of(1, "error in billing", ""), Document.of(2, "error in login", ""),
				Document.of(3, "error in search", ""), Document.of(4, "error in export", "")));

		assertThat(ids(corpus.search("error billing", 10, NONE)).get(0)).isEqualTo(1);
	}

	@Test
	void theTitleCountsMoreThanTheBody() {
		TfIdfIndex corpus = new TfIdfIndex(List.of(
				Document.of(1, "Cache is stale", "Mentioned once: the database timeout is long."),
				Document.of(2, "Database timeout", "Mentioned once: the cache is stale.")));

		assertThat(ids(corpus.search("database timeout", 10, NONE))).containsExactly(2, 1);
		assertThat(ids(corpus.search("cache stale", 10, NONE))).containsExactly(1, 2);
	}

	@Test
	void equalScoresAreOrderedByTheNewestIssueFirst() {
		TfIdfIndex corpus = new TfIdfIndex(List.of(
				Document.of(5, "Same words here", ""), Document.of(9, "Same words here", ""),
				Document.of(7, "Same words here", "")));

		assertThat(ids(corpus.search("same words", 10, NONE))).containsExactly(9, 7, 5);
	}

	@Test
	void theLimitAndTheExcludedIdsAreRespected() {
		assertThat(ids(index.search("login crash", 1, NONE))).containsExactly(3);
		assertThat(ids(index.search("login crash", 10, Set.of(3)))).containsExactly(1);
		assertThat(index.search("login crash", 0, NONE)).isEmpty();
	}

	@Test
	void aQueryOfOnlyCommonWordsOrNothingFindsNothing() {
		assertThat(index.search("the and with", 10, NONE)).isEmpty();
		assertThat(index.search("", 10, NONE)).isEmpty();
	}

	@Test
	void anEmptyCorpusIsFine() {
		TfIdfIndex empty = new TfIdfIndex(List.of());

		assertThat(empty.size()).isZero();
		assertThat(empty.search("anything", 5, NONE)).isEmpty();
	}
}
