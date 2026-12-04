package cz.cvut.pmassistant.suggestion.persistence;

import java.time.Instant;
import java.util.List;
import java.util.Optional;
import java.util.UUID;

import org.springframework.data.domain.Pageable;
import org.springframework.data.jpa.repository.Modifying;
import org.springframework.data.jpa.repository.Query;
import org.springframework.data.repository.Repository;
import org.springframework.data.repository.query.Param;
import org.springframework.transaction.annotation.Transactional;

import cz.cvut.pmassistant.suggestion.SuggestionStatus;

/**
 * Suggestions, always asked for within a workspace (the bare {@link Repository}, as for runs). The status changes
 * only through the two conditional updates below: each one names the status the suggestion must have now, and
 * answers how many rows it changed, so zero means somebody else got there first.
 */
public interface SuggestionRepository extends Repository<Suggestion, UUID> {

	Suggestion save(Suggestion suggestion);

	Optional<Suggestion> findByIdAndWorkspaceId(UUID id, UUID workspaceId);

	/** The suggestion a run made; a run makes at most one. */
	Optional<Suggestion> findByRunIdAndWorkspaceId(UUID runId, UUID workspaceId);

	/** The workspace's suggestions, newest first. */
	List<Suggestion> findByWorkspaceIdOrderByCreatedAtDesc(UUID workspaceId, Pageable pageable);

	/** The workspace's suggestions in one status, newest first. */
	List<Suggestion> findByWorkspaceIdAndStatusOrderByCreatedAtDesc(UUID workspaceId, SuggestionStatus status,
			Pageable pageable);

	/**
	 * Suggestions of every workspace in one status that were decided before a moment. For the start-up check of
	 * interrupted executions only: it is the one lookup that does not name a workspace, because nobody asks.
	 */
	List<Suggestion> findByStatusAndDecidedAtBefore(SuggestionStatus status, Instant decidedBefore);

	/** A person's decision: {@code from} becomes {@code to}, and the time of the decision is kept. */
	@Transactional
	@Modifying(flushAutomatically = true, clearAutomatically = true)
	@Query("""
			update Suggestion p set p.status = :to, p.decidedAt = :at
			where p.id = :id and p.workspaceId = :workspaceId and p.status = :from""")
	int decide(@Param("id") UUID id, @Param("workspaceId") UUID workspaceId, @Param("from") SuggestionStatus from,
			@Param("to") SuggestionStatus to, @Param("at") Instant at);

	/** The end of the execution; {@code appliedAt} is null when the suggestion failed. */
	@Transactional
	@Modifying(flushAutomatically = true, clearAutomatically = true)
	@Query("""
			update Suggestion p set p.status = :to, p.appliedAt = :appliedAt
			where p.id = :id and p.workspaceId = :workspaceId and p.status = :from""")
	int finish(@Param("id") UUID id, @Param("workspaceId") UUID workspaceId, @Param("from") SuggestionStatus from,
			@Param("to") SuggestionStatus to, @Param("appliedAt") Instant appliedAt);
}
