package cz.cvut.pmassistant.audit.web;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;

import java.sql.Timestamp;
import java.time.Instant;
import java.util.List;
import java.util.Map;
import java.util.Set;
import java.util.UUID;

import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.data.jpa.test.autoconfigure.DataJpaTest;
import org.springframework.boot.jdbc.test.autoconfigure.AutoConfigureTestDatabase;
import org.springframework.context.annotation.Import;
import org.springframework.jdbc.core.JdbcTemplate;

import cz.cvut.pmassistant.agent.persistence.PostgresTestConfig;
import cz.cvut.pmassistant.api.ApiException;
import cz.cvut.pmassistant.audit.AuditEvent;
import cz.cvut.pmassistant.audit.AuditEventType;
import cz.cvut.pmassistant.audit.persistence.JpaAuditLog;
import cz.cvut.pmassistant.audit.web.AuditQueries.AuditPage;
import cz.cvut.pmassistant.audit.web.AuditQueries.Filter;
import cz.cvut.pmassistant.tenant.WorkspaceRef;
import cz.cvut.pmassistant.tenant.persistence.TenantFixtures;

/** Reading the audit log back in a real Postgres: every filter, paging, and the wall between workspaces. */
@DataJpaTest
@AutoConfigureTestDatabase(replace = AutoConfigureTestDatabase.Replace.NONE)
@Import({ PostgresTestConfig.class, AuditQueries.class, JpaAuditLog.class })
class AuditQueriesTest {

	private static final UUID RUN = UUID.fromString("00000000-0000-0000-0000-0000000000d1");
	private static final UUID SUGGESTION = UUID.fromString("00000000-0000-0000-0000-0000000000e1");

	@Autowired
	AuditQueries queries;
	@Autowired
	JpaAuditLog log;
	@Autowired
	JdbcTemplate jdbc;

	private final UUID workspaceId = UUID.randomUUID();
	private final UUID otherId = UUID.randomUUID();
	private final WorkspaceRef workspace = new WorkspaceRef(workspaceId, 11, Set.of(), null);

	@BeforeEach
	void threeEventsAndOneOfSomeoneElse() {
		TenantFixtures.workspace(jdbc, workspaceId);
		TenantFixtures.workspace(jdbc, otherId);
		log.record(new AuditEvent(workspaceId, AuditEventType.RUN_STARTED, "triage", RUN, null, 12, null));
		log.record(new AuditEvent(workspaceId, AuditEventType.RUN_COMPLETED, "triage", RUN, null, 12,
				Map.of("steps", 3)));
		log.record(new AuditEvent(workspaceId, AuditEventType.TOOL_CALLED, "triage", UUID.randomUUID(), SUGGESTION, 13,
				null));
		log.record(new AuditEvent(otherId, AuditEventType.RUN_STARTED, "triage", RUN, null, 12, null));
	}

	private List<String> types(Filter filter) {
		return queries.search(workspace, filter, 0).events().stream().map(AuditQueries.AuditView::type).toList();
	}

	@Test
	void everythingOfTheWorkspaceComesOldestFirstAndNothingOfAnother() {
		AuditPage page = queries.search(workspace, new Filter(null, null, null, null, null, null), 0);

		assertThat(page.events()).extracting(AuditQueries.AuditView::type).containsExactly("RUN_STARTED",
				"RUN_COMPLETED", "TOOL_CALLED");
		assertThat(page.events().get(1).payload()).containsEntry("steps", 3);
		assertThat(page.hasMore()).isFalse();
	}

	@Test
	void eachFilterNarrowsTheSearch() {
		assertThat(types(new Filter(null, RUN, null, null, null, null))).containsExactly("RUN_STARTED", "RUN_COMPLETED");
		assertThat(types(new Filter(SUGGESTION, null, null, null, null, null))).containsExactly("TOOL_CALLED");
		assertThat(types(new Filter(null, null, 13, null, null, null))).containsExactly("TOOL_CALLED");
		assertThat(types(new Filter(null, null, null, "RUN_COMPLETED", null, null))).containsExactly("RUN_COMPLETED");
	}

	@Test
	void theTimeFilterIncludesTheStartAndExcludesTheEnd() {
		UUID timed = UUID.randomUUID();
		TenantFixtures.workspace(jdbc, timed);
		Instant noon = Instant.parse("2026-11-28T12:00:00Z");
		for (int minute = 0; minute < 3; minute++) {
			jdbc.update("insert into audit_event (occurred_at, workspace_id, type, actor) values (?, ?, ?, 'triage')",
					Timestamp.from(noon.plusSeconds(60L * minute)), timed, "TOOL_CALLED");
		}
		WorkspaceRef timedWorkspace = new WorkspaceRef(timed, 11, Set.of(), null);
		Instant second = noon.plusSeconds(60);

		List<Instant> from = queries.search(timedWorkspace, new Filter(null, null, null, null, second, null), 0)
				.events().stream().map(AuditQueries.AuditView::occurredAt).toList();
		List<Instant> before = queries.search(timedWorkspace, new Filter(null, null, null, null, null, second), 0)
				.events().stream().map(AuditQueries.AuditView::occurredAt).toList();

		assertThat(from).containsExactly(second, noon.plusSeconds(120));
		assertThat(before).containsExactly(noon);
	}

	@Test
	void eventsWrittenUnderTheFormerNameOfASuggestionAreFoundAndShownUnderTheCurrentOne() {
		jdbc.update("insert into audit_event (workspace_id, type, actor, issue_number) values (?, ?, 'triage', 14)",
				workspaceId, "PROPOSAL_CREATED");
		log.record(new AuditEvent(workspaceId, AuditEventType.SUGGESTION_CREATED, "triage", null, null, 15, null));

		assertThat(types(new Filter(null, null, null, "SUGGESTION_CREATED", null, null)))
				.containsExactly("SUGGESTION_CREATED", "SUGGESTION_CREATED");
		assertThat(types(new Filter(null, null, 14, null, null, null))).containsExactly("SUGGESTION_CREATED");
	}

	@Test
	void aTypeThatDoesNotExistIsABadRequest() {
		assertThatThrownBy(() -> queries.search(workspace, new Filter(null, null, null, "NOPE", null, null), 0))
				.isInstanceOf(ApiException.class).hasMessageContaining("NOPE");
	}

	@Test
	void aPageHoldsFiftyEventsAndTheNextOneTheRest() {
		for (int i = 0; i < 52; i++) {
			log.record(new AuditEvent(workspaceId, AuditEventType.TOOL_CALLED, "triage", null, null, 99, null));
		}
		Filter manyOnIssueNinetyNine = new Filter(null, null, 99, null, null, null);

		AuditPage first = queries.search(workspace, manyOnIssueNinetyNine, 0);
		AuditPage second = queries.search(workspace, manyOnIssueNinetyNine, 1);

		assertThat(first.events()).hasSize(AuditQueries.PAGE_SIZE);
		assertThat(first.hasMore()).isTrue();
		assertThat(second.events()).hasSize(2);
		assertThat(second.hasMore()).isFalse();
		assertThat(second.page()).isEqualTo(1);
	}
}
