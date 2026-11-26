package cz.cvut.pmassistant.agent.quota;

import static org.assertj.core.api.Assertions.assertThat;

import java.sql.Timestamp;
import java.time.Duration;
import java.time.Instant;
import java.util.Set;
import java.util.UUID;

import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.data.jpa.test.autoconfigure.DataJpaTest;
import org.springframework.boot.jdbc.test.autoconfigure.AutoConfigureTestDatabase;
import org.springframework.boot.test.context.TestConfiguration;
import org.springframework.context.annotation.Bean;
import org.springframework.context.annotation.Import;
import org.springframework.jdbc.core.JdbcTemplate;

import cz.cvut.pmassistant.agent.persistence.PostgresTestConfig;
import cz.cvut.pmassistant.agent.quota.RunQuotaService.Decision;
import cz.cvut.pmassistant.agent.quota.RunQuotaService.Rejection;
import cz.cvut.pmassistant.audit.persistence.AuditEntry;
import cz.cvut.pmassistant.audit.persistence.AuditEntryRepository;
import cz.cvut.pmassistant.audit.persistence.JpaAuditLog;
import cz.cvut.pmassistant.config.AppProperties;
import cz.cvut.pmassistant.tenant.WorkspaceRef;
import cz.cvut.pmassistant.tenant.persistence.TenantFixtures;

/** One team lead cannot use up the shared LLM budget: tokens per day, runs in progress, and a live installation. */
@DataJpaTest
@AutoConfigureTestDatabase(replace = AutoConfigureTestDatabase.Replace.NONE)
@Import({ PostgresTestConfig.class, RunQuotaServiceTest.Limits.class, RunQuotaService.class, JpaAuditLog.class })
class RunQuotaServiceTest {

	private static final Instant NOW = PostgresTestConfig.NOW;

	/** Quota 1000 tokens, two runs at a time, a run counts as dead after 15 minutes. */
	@TestConfiguration(proxyBeanMethods = false)
	static class Limits {

		@Bean
		AppProperties appProperties() {
			return new AppProperties(
					new AppProperties.Github("1", "slug", "key.pem", "cid", "secret", null, "2026-03-10"),
					new AppProperties.Llm("http://localhost:11434/v1", null, "model"),
					new AppProperties.Defaults(1000, 2, Duration.ofMinutes(15)),
					new AppProperties.Triage(new AppProperties.Limits(10, Duration.ofSeconds(90), 60_000,
							Duration.ofSeconds(30), 4096)));
		}
	}

	@Autowired
	RunQuotaService quota;
	@Autowired
	AuditEntryRepository audit;
	@Autowired
	JdbcTemplate jdbc;

	private final UUID workspaceId = UUID.randomUUID();
	private WorkspaceRef workspace;

	@BeforeEach
	void aWorkspaceOnALiveInstallation() {
		TenantFixtures.workspace(jdbc, workspaceId);
		workspace = refOf(workspaceId);
	}

	private WorkspaceRef refOf(UUID id) {
		long installation = jdbc.queryForObject("""
				select i.github_installation_id from workspace w
				join github_installation i on i.id = w.installation_id where w.id = ?""", Long.class, id);
		return new WorkspaceRef(id, installation, Set.of(), null);
	}

	private void run(UUID workspace, String status, Instant startedAt, int input, int output) {
		jdbc.update("""
				insert into agent_run (id, workspace_id, agent, trigger_source, status, started_at, input_tokens,
				    output_tokens, model) values (?, ?, 'triage', 'MANUAL', ?, ?, ?, ?, 'm')""", UUID.randomUUID(),
				workspace, status, Timestamp.from(startedAt), input, output);
	}

	@Test
	void aWorkspaceWithoutRecentRunsMayStart() {
		assertThat(quota.checkCanStart(workspace, "ada").allowed()).isTrue();
		assertThat(audit.findByWorkspaceIdOrderByIdAsc(workspaceId)).as("an allowed run leaves no event").isEmpty();
	}

	@Test
	void whenTheRunsOfTheLastDayUsedTheQuotaTheNextRunIsRefused() {
		run(workspaceId, "COMPLETED", NOW.minus(Duration.ofHours(3)), 400, 100);
		run(workspaceId, "COMPLETED", NOW.minus(Duration.ofHours(1)), 300, 200);

		Decision decision = quota.checkCanStart(workspace, "ada");

		assertThat(decision.rejection()).isEqualTo(Rejection.DAILY_TOKEN_QUOTA_EXCEEDED);
		assertThat(decision.detail()).contains("1000").contains("1000 in the last 24 hours");
	}

	@Test
	void justUnderTheQuotaStillMayStart() {
		run(workspaceId, "COMPLETED", NOW.minus(Duration.ofHours(1)), 600, 399);

		assertThat(quota.checkCanStart(workspace, "ada").allowed()).isTrue();
	}

	@Test
	void tokensOlderThanADayAndOfOtherWorkspacesDoNotCount() {
		UUID other = UUID.randomUUID();
		TenantFixtures.workspace(jdbc, other);
		run(workspaceId, "COMPLETED", NOW.minus(Duration.ofHours(25)), 5000, 5000);
		run(other, "COMPLETED", NOW.minus(Duration.ofHours(1)), 5000, 5000);

		assertThat(quota.checkCanStart(workspace, "ada").allowed()).isTrue();
		assertThat(quota.checkCanStart(refOf(other), "bob").rejection()).isEqualTo(Rejection.DAILY_TOKEN_QUOTA_EXCEEDED);
	}

	@Test
	void whenTheMostRunsAreInProgressTheNextOneIsRefused() {
		run(workspaceId, "RUNNING", NOW.minus(Duration.ofMinutes(2)), 0, 0);
		assertThat(quota.checkCanStart(workspace, "ada").allowed()).isTrue();

		run(workspaceId, "RUNNING", NOW.minus(Duration.ofMinutes(1)), 0, 0);

		Decision decision = quota.checkCanStart(workspace, "ada");
		assertThat(decision.rejection()).isEqualTo(Rejection.TOO_MANY_RUNS);
		assertThat(decision.detail()).contains("2 runs").contains("limit 2");
	}

	@Test
	void queuedRunsCountAsInProgressSoABurstOfRequestsCannotPassTheLimit() {
		run(workspaceId, "QUEUED", NOW.minus(Duration.ofSeconds(20)), 0, 0);
		run(workspaceId, "QUEUED", NOW.minus(Duration.ofSeconds(10)), 0, 0);

		assertThat(quota.checkCanStart(workspace, "ada").rejection()).isEqualTo(Rejection.TOO_MANY_RUNS);
	}

	@Test
	void finishedRunsAndRunsTakenForDeadDoNotBlockNewOnes() {
		run(workspaceId, "COMPLETED", NOW.minus(Duration.ofMinutes(2)), 0, 0);
		run(workspaceId, "RUNNING", NOW.minus(Duration.ofMinutes(16)), 0, 0);
		run(workspaceId, "RUNNING", NOW.minus(Duration.ofHours(3)), 0, 0);

		assertThat(quota.checkCanStart(workspace, "ada").allowed()).isTrue();
	}

	@Test
	void aRemovedOrSuspendedInstallationOrAnUnknownOneIsRefused() {
		assertThat(quota.checkCanStart(new WorkspaceRef(workspaceId, 424242, Set.of(), null), "ada").rejection())
				.isEqualTo(Rejection.INSTALLATION_UNAVAILABLE);

		jdbc.update("update github_installation set removed_at = now()");
		assertThat(quota.checkCanStart(workspace, "ada").rejection()).isEqualTo(Rejection.INSTALLATION_UNAVAILABLE);

		jdbc.update("update github_installation set removed_at = null, suspended_at = now()");
		assertThat(quota.checkCanStart(workspace, "ada").rejection()).isEqualTo(Rejection.INSTALLATION_UNAVAILABLE);
	}

	@Test
	void everyRefusalIsWrittenToTheAuditLogWithItsReason() {
		run(workspaceId, "RUNNING", NOW.minus(Duration.ofMinutes(2)), 0, 0);
		run(workspaceId, "RUNNING", NOW.minus(Duration.ofMinutes(1)), 0, 0);

		quota.checkCanStart(workspace, "ada");

		AuditEntry entry = audit.findByWorkspaceIdOrderByIdAsc(workspaceId).get(0);
		assertThat(entry.getType()).isEqualTo("RUN_REJECTED");
		assertThat(entry.getActor()).isEqualTo("ada");
		assertThat(entry.getPayload()).containsEntry("reason", "TOO_MANY_RUNS");
	}
}
