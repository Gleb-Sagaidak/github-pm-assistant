package cz.cvut.pmassistant.suggestion.persistence;

import java.util.Collection;
import java.util.List;
import java.util.UUID;

import org.springframework.data.repository.Repository;

/**
 * Actions of suggestions. They are reached through a suggestion that was already opened within its workspace, so
 * there is no workspace in the lookups here.
 */
public interface SuggestedActionRepository extends Repository<SuggestedAction, UUID> {

	SuggestedAction save(SuggestedAction action);

	List<SuggestedAction> findBySuggestionIdOrderBySeqAsc(UUID suggestionId);

	/** The actions of several suggestions at once, in the order they are applied; for lists. */
	List<SuggestedAction> findBySuggestionIdInOrderBySeqAsc(Collection<UUID> suggestionIds);
}
