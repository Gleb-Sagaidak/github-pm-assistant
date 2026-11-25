package cz.cvut.pmassistant.tenant.labels;

import java.util.Comparator;
import java.util.List;
import java.util.Locale;
import java.util.Optional;

/**
 * The labels an agent run may use, frozen when the run starts: the labels of one repository that GitHub still
 * has and that carry a role of {@link LabelRole#CATEGORY}, {@link LabelRole#PRIORITY} or {@link LabelRole#TOPIC}.
 * Labels that are ignored or have no role are not in it, so an agent can neither see nor set them.
 * <p>
 * The schema of the result, the prompt, the tools and the validator all read this one object, so inside a run
 * they cannot disagree even if the team lead changes roles meanwhile. The order is fixed (priorities by rank,
 * the rest by name), so the same labels always give the same prompt.
 */
public record LabelSnapshot(List<Entry> labels) {

	/**
	 * @param definition   what the label means; for categories and priorities it falls back to the description on GitHub
	 * @param priorityRank 1 is the most urgent; set only for priorities
	 */
	public record Entry(String name, String description, LabelRole role, String definition, Integer priorityRank) {
	}

	private static final Comparator<Entry> ORDER = Comparator.comparing(Entry::role)
			.thenComparing(entry -> entry.priorityRank() == null ? 0 : entry.priorityRank())
			.thenComparing(entry -> entry.name().toLowerCase(Locale.ROOT));

	public LabelSnapshot {
		for (Entry entry : labels) {
			if (entry.role() == null || entry.role() == LabelRole.IGNORE) {
				throw new IllegalArgumentException("A snapshot holds only labels an agent may use: " + entry.name());
			}
		}
		labels = labels.stream().sorted(ORDER).toList();
	}

	public List<Entry> categories() {
		return withRole(LabelRole.CATEGORY);
	}

	/** Most urgent first. */
	public List<Entry> priorities() {
		return withRole(LabelRole.PRIORITY);
	}

	public List<Entry> topics() {
		return withRole(LabelRole.TOPIC);
	}

	/** Finds a label by name, ignoring case: GitHub does not tell labels apart by case either. */
	public Optional<Entry> find(String name) {
		return labels.stream().filter(entry -> entry.name().equalsIgnoreCase(name)).findFirst();
	}

	private List<Entry> withRole(LabelRole role) {
		return labels.stream().filter(entry -> entry.role() == role).toList();
	}
}
