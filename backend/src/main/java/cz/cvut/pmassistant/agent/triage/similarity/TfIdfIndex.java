package cz.cvut.pmassistant.agent.triage.similarity;

import java.util.ArrayList;
import java.util.Comparator;
import java.util.HashMap;
import java.util.List;
import java.util.Map;
import java.util.Set;

/**
 * Finds the documents most like a piece of text: TF-IDF weights and cosine similarity, computed in memory. The
 * triage agent builds one over the issues of a repository once per run. Doing this locally, instead of asking
 * GitHub's search, costs no rate limit and gives the same answer every time, which the evaluation needs.
 * <p>
 * A word's weight in a document is {@code 1 + ln(count)}, so a word repeated ten times is not ten times as
 * important, multiplied by how rare the word is among all documents. Documents and the query are compared as
 * unit vectors, so a long document does not win just by being long.
 */
public final class TfIdfIndex {

	/** A document to index; {@code id} is what a hit refers to (an issue number). */
	public record Document(int id, String text) {

		/** The title counts twice: it says what an issue is about more reliably than its body. */
		public static Document of(int id, String title, String body) {
			String safeTitle = title == null ? "" : title;
			return new Document(id, safeTitle + "\n" + safeTitle + "\n" + (body == null ? "" : body));
		}
	}

	/** A document and how much like the query it is: 0 (nothing in common) to 1 (the same words). */
	public record Hit(int id, double score) {
	}

	private final Map<String, Double> idf = new HashMap<>();
	private final Map<Integer, Map<String, Double>> vectors = new HashMap<>();

	public TfIdfIndex(List<Document> documents) {
		List<Map<String, Integer>> counts = new ArrayList<>();
		Map<String, Integer> documentFrequency = new HashMap<>();
		for (Document document : documents) {
			Map<String, Integer> count = count(Tokenizer.tokens(document.text()));
			counts.add(count);
			count.keySet().forEach(word -> documentFrequency.merge(word, 1, Integer::sum));
		}
		int total = documents.size();
		// Smoothed, so a word found in every document still has a small positive weight and none divides by zero.
		documentFrequency.forEach((word, frequency) -> idf.put(word, Math.log((total + 1.0) / (frequency + 1.0)) + 1));
		for (int i = 0; i < documents.size(); i++) {
			vectors.put(documents.get(i).id(), unitVector(counts.get(i)));
		}
	}

	public int size() {
		return vectors.size();
	}

	/**
	 * The most similar documents, best first; equal scores are ordered by id, newest (highest) first, so the answer
	 * never depends on hash order. Documents that share no word with the query are not returned.
	 *
	 * @param excluded ids that must not appear, such as the issue being triaged
	 */
	public List<Hit> search(String query, int limit, Set<Integer> excluded) {
		Map<String, Double> queryVector = unitVector(count(Tokenizer.tokens(query)));
		if (queryVector.isEmpty() || limit <= 0) {
			return List.of();
		}
		List<Hit> hits = new ArrayList<>();
		vectors.forEach((id, vector) -> {
			if (!excluded.contains(id)) {
				double score = dot(queryVector, vector);
				if (score > 0) {
					hits.add(new Hit(id, score));
				}
			}
		});
		hits.sort(Comparator.comparingDouble(Hit::score).reversed().thenComparing(Comparator.comparingInt(Hit::id).reversed()));
		return List.copyOf(hits.subList(0, Math.min(limit, hits.size())));
	}

	private static Map<String, Integer> count(List<String> words) {
		Map<String, Integer> count = new HashMap<>();
		words.forEach(word -> count.merge(word, 1, Integer::sum));
		return count;
	}

	/** Weights of the known words only (a word no document has cannot match anything), scaled to length 1. */
	private Map<String, Double> unitVector(Map<String, Integer> count) {
		Map<String, Double> vector = new HashMap<>();
		double squares = 0;
		for (Map.Entry<String, Integer> entry : count.entrySet()) {
			Double wordIdf = idf.get(entry.getKey());
			if (wordIdf != null) {
				double weight = (1 + Math.log(entry.getValue())) * wordIdf;
				vector.put(entry.getKey(), weight);
				squares += weight * weight;
			}
		}
		double length = Math.sqrt(squares);
		if (length > 0) {
			vector.replaceAll((word, weight) -> weight / length);
		}
		return vector;
	}

	private static double dot(Map<String, Double> small, Map<String, Double> other) {
		double sum = 0;
		for (Map.Entry<String, Double> entry : small.entrySet()) {
			Double weight = other.get(entry.getKey());
			if (weight != null) {
				sum += entry.getValue() * weight;
			}
		}
		return sum;
	}
}
