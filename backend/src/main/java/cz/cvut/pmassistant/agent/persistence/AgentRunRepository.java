package cz.cvut.pmassistant.agent.persistence;

import java.time.Instant;
import java.util.List;
import java.util.Optional;
import java.util.UUID;

import org.springframework.data.domain.Pageable;
import org.springframework.data.jpa.repository.Query;
import org.springframework.data.repository.Repository;
import org.springframework.data.repository.query.Param;

/**
 * Runs, always asked for within a workspace. It extends the bare {@link Repository} on purpose: no
 * {@code findById(id)} without a workspace exists, so a run of another workspace cannot be reached by guessing
 * its id. An unknown or foreign id looks the same, as "not found".
 */
public interface AgentRunRepository extends Repository<AgentRun, UUID> {

	AgentRun save(AgentRun run);

	Optional<AgentRun> findByIdAndWorkspaceId(UUID id, UUID workspaceId);

	/** The workspace's runs, newest first. */
	List<AgentRun> findByWorkspaceIdOrderByStartedAtDesc(UUID workspaceId, Pageable pageable);

	/** Input plus output tokens of the workspace's runs that started at or after {@code since}. */
	@Query("""
			select coalesce(sum(r.inputTokens + r.outputTokens), 0L) from AgentRun r
			where r.workspaceId = :workspaceId and r.startedAt >= :since""")
	long sumTokensSince(@Param("workspaceId") UUID workspaceId, @Param("since") Instant since);

	/** How many of the workspace's runs are marked running and started at or after {@code since}. */
	@Query("""
			select count(r) from AgentRun r
			where r.workspaceId = :workspaceId and r.status = cz.cvut.pmassistant.agent.persistence.RunStatus.RUNNING
			and r.startedAt >= :since""")
	long countRunningSince(@Param("workspaceId") UUID workspaceId, @Param("since") Instant since);
}
