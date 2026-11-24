package cz.cvut.pmassistant.audit.persistence;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;

import java.util.List;
import java.util.Map;
import java.util.UUID;

import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.data.jpa.test.autoconfigure.DataJpaTest;
import org.springframework.boot.jdbc.test.autoconfigure.AutoConfigureTestDatabase;
import org.springframework.context.annotation.Import;
import org.springframework.dao.DataIntegrityViolationException;
import org.springframework.jdbc.core.JdbcTemplate;

import cz.cvut.pmassistant.agent.persistence.PostgresTestConfig;
import cz.cvut.pmassistant.audit.AuditEvent;
import cz.cvut.pmassistant.audit.AuditEventType;
import cz.cvut.pmassistant.tenant.persistence.TenantFixtures;

/** Audit events in a real Postgres: they keep their details, their time and their workspace. */
@DataJpaTest
@AutoConfigureTestDatabase(replace = AutoConfigureTestDatabase.Replace.NONE)
@Import({ PostgresTestConfig.class, JpaAuditLog.class })
class AuditLogTest {

	@Autowired
	JpaAuditLog log;
	@Autowired
	AuditEntryRepository entries;
	@Autowired
	JdbcTemplate jdbc;

	@Test
	void anEventIsStoredWithItsDetailsAndTheTimeOfTheClock() {
		UUID workspace = UUID.randomUUID();
		TenantFixtures.workspace(jdbc, workspace);

		log.record(AuditEvent.of(AuditEventType.WORKSPACE_CREATED, workspace, "ada",
				Map.of("repoIds", List.of(4242, 4243), "name", "Team A")));

		List<AuditEntry> stored = entries.findByWorkspaceIdOrderByIdAsc(workspace);
		assertThat(stored).hasSize(1);
		AuditEntry entry = stored.get(0);
		assertThat(entry.getType()).isEqualTo("WORKSPACE_CREATED");
		assertThat(entry.getActor()).isEqualTo("ada");
		assertThat(entry.getOccurredAt()).isEqualTo(PostgresTestConfig.NOW);
		assertThat(entry.getPayload()).containsEntry("name", "Team A").containsEntry("repoIds", List.of(4242, 4243));
		assertThat(entry.getRunId()).isNull();
	}

	@Test
	void eventsAreReadPerWorkspaceInTheOrderTheyHappened() {
		UUID mine = UUID.randomUUID();
		UUID other = UUID.randomUUID();
		TenantFixtures.workspace(jdbc, mine);
		TenantFixtures.workspace(jdbc, other);

		log.record(AuditEvent.of(AuditEventType.WORKSPACE_CREATED, mine, "ada", null));
		log.record(AuditEvent.of(AuditEventType.WORKSPACE_CREATED, other, "bob", null));
		log.record(AuditEvent.of(AuditEventType.LABELS_CONFIRMED, mine, "ada", Map.of("repoId", 4242)));

		assertThat(entries.findByWorkspaceIdOrderByIdAsc(mine)).extracting(AuditEntry::getType)
				.containsExactly("WORKSPACE_CREATED", "LABELS_CONFIRMED");
		assertThat(entries.findByWorkspaceIdOrderByIdAsc(other)).extracting(AuditEntry::getActor)
				.containsExactly("bob");
	}

	@Test
	void anEventForAWorkspaceThatDoesNotExistIsRejected() {
		AuditEvent event = AuditEvent.of(AuditEventType.LABELS_CONFIRMED, UUID.randomUUID(), "ada", null);

		assertThatThrownBy(() -> log.record(event)).isInstanceOf(DataIntegrityViolationException.class);
	}
}
