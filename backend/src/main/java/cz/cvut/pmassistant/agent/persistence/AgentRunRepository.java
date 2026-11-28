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

	/** Whose run it is, for the recorder: the steps of a run arrive with its id only. */
	interface RunOwner {

		UUID getWorkspaceId();

		Integer getIssueNumber();

		String getAgent();
	}

	/**
	 * Only for code that already holds the id of a run it is recording, never for an id from a request: it does
	 * not look at the workspace.
	 */
	@Query("""
			select r.workspaceId as workspaceId, r.issueNumber as issueNumber, r.agent as agent
			from AgentRun r where r.id = :id""")
	Optional<RunOwner> findOwnerById(@Param("id") UUID id);

	/** The workspace's runs, newest first. */
	List<AgentRun> findByWorkspaceIdOrderByStartedAtDesc(UUID workspaceId, Pageable pageable);

	/** Input plus output tokens of the workspace's runs that started at or after {@code since}. */
	@Query("""
			select coalesce(sum(r.inputTokens + r.outputTokens), 0L) from AgentRun r
			where r.workspaceId = :workspaceId and r.startedAt >= :since""")
	long sumTokensSince(@Param("workspaceId") UUID workspaceId, @Param("since") Instant since);

	/**
	 * How many of the workspace's runs are in progress, queued or running, and started at or after {@code since}.
	 * Queued runs count too: otherwise a burst of requests would all pass the limit before the first one starts.
	 */
	@Query("""
			select count(r) from AgentRun r
			where r.workspaceId = :workspaceId and r.status in (cz.cvut.pmassistant.agent.persistence.RunStatus.QUEUED,
			cz.cvut.pmassistant.agent.persistence.RunStatus.RUNNING)
			and r.startedAt >= :since""")
	long countInProgressSince(@Param("workspaceId") UUID workspaceId, @Param("since") Instant since);

	/**
	 * Runs of one agent on one issue that are queued or running and started at or after {@code since}, newest
	 * first. Page with a size of one to get the latest.
	 */
	@Query("""
			select r from AgentRun r
			where r.workspaceId = :workspaceId and r.githubRepoId = :githubRepoId and r.issueNumber = :issueNumber
			and r.agent = :agent and r.startedAt >= :since
			and r.status in (cz.cvut.pmassistant.agent.persistence.RunStatus.QUEUED,
			cz.cvut.pmassistant.agent.persistence.RunStatus.RUNNING)
			order by r.startedAt desc""")
	List<AgentRun> findInProgressForIssue(@Param("workspaceId") UUID workspaceId,
			@Param("githubRepoId") long githubRepoId, @Param("issueNumber") int issueNumber,
			@Param("agent") String agent, @Param("since") Instant since, Pageable pageable);
}
