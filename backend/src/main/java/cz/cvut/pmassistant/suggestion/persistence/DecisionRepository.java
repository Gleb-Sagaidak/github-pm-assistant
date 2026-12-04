package cz.cvut.pmassistant.suggestion.persistence;

import java.util.Optional;
import java.util.UUID;

import org.springframework.data.repository.Repository;

/** Decisions, reached through a suggestion that was already opened within its workspace. */
public interface DecisionRepository extends Repository<Decision, UUID> {

	Decision save(Decision decision);

	Optional<Decision> findBySuggestionId(UUID suggestionId);
}
