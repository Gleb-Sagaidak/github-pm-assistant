package cz.cvut.pmassistant.proposal.persistence;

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

import cz.cvut.pmassistant.proposal.ProposalStatus;

/**
 * Proposals, always asked for within a workspace (the bare {@link Repository}, as for runs). The status changes
 * only through the two conditional updates below: each one names the status the proposal must have now, and
 * answers how many rows it changed, so zero means somebody else got there first.
 */
public interface ProposalRepository extends Repository<Proposal, UUID> {

	Proposal save(Proposal proposal);

	Optional<Proposal> findByIdAndWorkspaceId(UUID id, UUID workspaceId);

	/** The proposal a run made; a run makes at most one. */
	Optional<Proposal> findByRunIdAndWorkspaceId(UUID runId, UUID workspaceId);

	/** The workspace's proposals, newest first. */
	List<Proposal> findByWorkspaceIdOrderByCreatedAtDesc(UUID workspaceId, Pageable pageable);

	/** The workspace's proposals in one status, newest first. */
	List<Proposal> findByWorkspaceIdAndStatusOrderByCreatedAtDesc(UUID workspaceId, ProposalStatus status,
			Pageable pageable);

	/**
	 * Proposals of every workspace in one status that were decided before a moment. For the start-up check of
	 * interrupted executions only: it is the one lookup that does not name a workspace, because nobody asks.
	 */
	List<Proposal> findByStatusAndDecidedAtBefore(ProposalStatus status, Instant decidedBefore);

	/** A person's decision: {@code from} becomes {@code to}, and the time of the decision is kept. */
	@Transactional
	@Modifying(flushAutomatically = true, clearAutomatically = true)
	@Query("""
			update Proposal p set p.status = :to, p.decidedAt = :at
			where p.id = :id and p.workspaceId = :workspaceId and p.status = :from""")
	int decide(@Param("id") UUID id, @Param("workspaceId") UUID workspaceId, @Param("from") ProposalStatus from,
			@Param("to") ProposalStatus to, @Param("at") Instant at);

	/** The end of the execution; {@code appliedAt} is null when the proposal failed. */
	@Transactional
	@Modifying(flushAutomatically = true, clearAutomatically = true)
	@Query("""
			update Proposal p set p.status = :to, p.appliedAt = :appliedAt
			where p.id = :id and p.workspaceId = :workspaceId and p.status = :from""")
	int finish(@Param("id") UUID id, @Param("workspaceId") UUID workspaceId, @Param("from") ProposalStatus from,
			@Param("to") ProposalStatus to, @Param("appliedAt") Instant appliedAt);
}
