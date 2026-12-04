package cz.cvut.pmassistant.audit.persistence;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;

import java.util.Map;
import java.util.UUID;

import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.data.jpa.test.autoconfigure.DataJpaTest;
import org.springframework.boot.jdbc.test.autoconfigure.AutoConfigureTestDatabase;
import org.springframework.context.annotation.Import;
import org.springframework.jdbc.core.JdbcTemplate;

import cz.cvut.pmassistant.agent.persistence.PostgresTestConfig;
import cz.cvut.pmassistant.audit.AuditEvent;
import cz.cvut.pmassistant.audit.AuditEventType;
import cz.cvut.pmassistant.tenant.persistence.TenantFixtures;

/**
 * The trigger of {@code V7__suggestions.sql} in a real Postgres (NFR9): an audit event can be added, and no
 * statement, however it is written, changes or removes one.
 */
@DataJpaTest
@AutoConfigureTestDatabase(replace = AutoConfigureTestDatabase.Replace.NONE)
@Import({ PostgresTestConfig.class, JpaAuditLog.class })
class AuditImmutabilityTest {

	@Autowired
	JpaAuditLog log;
	@Autowired
	JdbcTemplate jdbc;

	private UUID workspace;

	@BeforeEach
	void recordAnEvent() {
		workspace = UUID.randomUUID();
		TenantFixtures.workspace(jdbc, workspace);
		log.record(AuditEvent.of(AuditEventType.WORKSPACE_CREATED, workspace, "ada", Map.of("name", "Team A")));
	}

	@Test
	void anEventCanBeAddedAndRead() {
		assertThat(jdbc.queryForObject("select count(*) from audit_event where workspace_id = ?", Integer.class,
				workspace)).isEqualTo(1);
	}

	@Test
	void anEventCannotBeChanged() {
		assertThatThrownBy(() -> jdbc.update("update audit_event set actor = 'mallory' where workspace_id = ?",
				workspace)).hasMessageContaining("append-only");
	}

	@Test
	void anEventCannotBeRemoved() {
		assertThatThrownBy(() -> jdbc.update("delete from audit_event where workspace_id = ?", workspace))
				.hasMessageContaining("append-only");
	}
}
