package cz.cvut.pmassistant.suggestion;

import static cz.cvut.pmassistant.agent.triage.TriageTestSupport.REPO;
import static cz.cvut.pmassistant.agent.triage.TriageTestSupport.issue;
import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.Mockito.when;

import java.util.ArrayList;
import java.util.List;
import java.util.Set;
import java.util.UUID;
import java.util.concurrent.Callable;
import java.util.concurrent.CountDownLatch;
import java.util.concurrent.ExecutorService;
import java.util.concurrent.Executors;
import java.util.concurrent.Future;

import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.data.jpa.test.autoconfigure.DataJpaTest;
import org.springframework.boot.jdbc.test.autoconfigure.AutoConfigureTestDatabase;
import org.springframework.context.annotation.Import;
import org.springframework.http.HttpStatus;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.test.context.bean.override.mockito.MockitoBean;
import org.springframework.test.context.event.ApplicationEvents;
import org.springframework.test.context.event.RecordApplicationEvents;
import org.springframework.transaction.annotation.Propagation;
import org.springframework.transaction.annotation.Transactional;

import cz.cvut.pmassistant.agent.AgentRunRecorder.RunStart;
import cz.cvut.pmassistant.agent.persistence.AgentRun;
import cz.cvut.pmassistant.agent.persistence.AgentRunRepository;
import cz.cvut.pmassistant.agent.persistence.PostgresTestConfig;
import cz.cvut.pmassistant.agent.triage.IssueSnapshot;
import cz.cvut.pmassistant.api.ApiException;
import cz.cvut.pmassistant.audit.persistence.AuditEntry;
import cz.cvut.pmassistant.audit.persistence.AuditEntryRepository;
import cz.cvut.pmassistant.audit.persistence.JpaAuditLog;
import cz.cvut.pmassistant.suggestion.persistence.Suggestion;
import cz.cvut.pmassistant.suggestion.persistence.SuggestionRepository;
import cz.cvut.pmassistant.tenant.ApprovalGuard;
import cz.cvut.pmassistant.tenant.CurrentUser;
import cz.cvut.pmassistant.tenant.WorkspaceRef;
import cz.cvut.pmassistant.tenant.persistence.TenantFixtures;

import tools.jackson.databind.json.JsonMapper;

/**
 * Decisions in a real Postgres, with real transactions: a suggestion is decided once, however the requests
 * arrive; a refusal leaves a trace and no decision; an approval announces itself only after it is stored.
 * Transactions commit on their own here, so the test runs without one and cleans up afterwards.
 */
@DataJpaTest
@AutoConfigureTestDatabase(replace = AutoConfigureTestDatabase.Replace.NONE)
@Import({ PostgresTestConfig.class, SuggestionDecisionService.class, JpaAuditLog.class })
@RecordApplicationEvents
@Transactional(propagation = Propagation.NOT_SUPPORTED)
class SuggestionDecisionServiceTest {

	private static final JsonMapper JSON = JsonMapper.shared();

	@Autowired
	SuggestionDecisionService service;
	@Autowired
	SuggestionRepository suggestions;
	@Autowired
	AgentRunRepository runs;
	@Autowired
	AuditEntryRepository audit;
	@Autowired
	JdbcTemplate jdbc;
	@Autowired
	ApplicationEvents events;
	@MockitoBean
	ApprovalGuard guard;

	private final UUID workspaceId = UUID.randomUUID();
	private final WorkspaceRef workspace = new WorkspaceRef(workspaceId, 11, Set.of(REPO), null);
	private CurrentUser ada;
	private UUID suggestion;

	@BeforeEach
	void aPendingSuggestionOfAdasWorkspaceAndAGuardThatLetsHerIn() {
		UUID owner = TenantFixtures.workspace(jdbc, workspaceId);
		ada = new CurrentUser(owner, 5001, "ada");
		when(guard.check(any(), any(), any())).thenReturn(new ApprovalGuard.Decision(null));
		suggestion = pendingSuggestion(workspaceId, REPO.githubRepoId());
	}

	@AfterEach
	void cleanTables() {
		TenantFixtures.cleanSuggestions(jdbc);
		jdbc.execute("delete from agent_run");
		TenantFixtures.clean(jdbc);
	}

	private UUID pendingSuggestion(UUID workspace, long repoId) {
		UUID run = UUID.randomUUID();
		runs.save(AgentRun.started(new RunStart(run, workspace, repoId, null, "triage", "MANUAL", null, "model",
				PostgresTestConfig.NOW)));
		IssueSnapshot snapshot = IssueSnapshot.from(issue(12, "Crash", "Body", List.of("feature"), List.of(), 0));
		return suggestions.save(Suggestion.pending(workspace, repoId, run, "triage", 12, JSON.valueToTree(snapshot),
				snapshot.hash(), JSON.createObjectNode(), null, PostgresTestConfig.NOW)).getId();
	}

	private SuggestionStatus status() {
		return suggestions.findByIdAndWorkspaceId(suggestion, workspaceId).orElseThrow().getStatus();
	}

	private int count(String table) {
		return jdbc.queryForObject("select count(*) from " + table, Integer.class);
	}

	private List<String> auditTypes() {
		return audit.findByWorkspaceIdOrderByIdAsc(workspaceId).stream().map(AuditEntry::getType).toList();
	}

	private static void assertRefused(Throwable thrown, HttpStatus status) {
		assertThat(thrown).isInstanceOfSatisfying(ApiException.class,
				e -> assertThat(e.getStatusCode()).isEqualTo(status));
	}

	@Test
	void anApprovalIsStoredWithWhoDecidedAndAnnouncedOnce() {
		service.approve(workspace, ada, suggestion, "looks right");

		assertThat(status()).isEqualTo(SuggestionStatus.APPROVED);
		assertThat(jdbc.queryForMap("select outcome, decided_by, comment from decision where suggestion_id = ?", suggestion))
				.containsEntry("outcome", "APPROVED").containsEntry("decided_by", "ada")
				.containsEntry("comment", "looks right");
		assertThat(auditTypes()).containsExactly("DECISION_APPROVED");
		AuditEntry event = audit.findByWorkspaceIdOrderByIdAsc(workspaceId).get(0);
		assertThat(event.getActor()).isEqualTo("ada");
		assertThat(event.getSuggestionId()).isEqualTo(suggestion);
		assertThat(events.stream(SuggestionApproved.class).toList())
				.containsExactly(new SuggestionApproved(suggestion, workspace));
	}

	@Test
	void aRejectionIsStoredAndAnnouncesNothing() {
		service.reject(workspace, ada, suggestion, null);

		assertThat(status()).isEqualTo(SuggestionStatus.REJECTED);
		assertThat(auditTypes()).containsExactly("DECISION_REJECTED");
		assertThat(events.stream(SuggestionApproved.class).toList()).isEmpty();
	}

	@Test
	void aSecondDecisionIsRefusedWith409AndChangesNothing() {
		service.approve(workspace, ada, suggestion, null);

		assertThatThrownBy(() -> service.approve(workspace, ada, suggestion, null)).satisfies(e -> assertRefused(e,
				HttpStatus.CONFLICT));
		assertThatThrownBy(() -> service.reject(workspace, ada, suggestion, null)).satisfies(e -> assertRefused(e,
				HttpStatus.CONFLICT));

		assertThat(status()).isEqualTo(SuggestionStatus.APPROVED);
		assertThat(count("decision")).isEqualTo(1);
		assertThat(auditTypes()).containsExactly("DECISION_APPROVED");
		assertThat(events.stream(SuggestionApproved.class).count()).isEqualTo(1);
	}

	@Test
	void twoApprovalsAtTheSameMomentLeaveExactlyOneDecisionAndOneAnnouncement() throws Exception {
		ExecutorService pool = Executors.newFixedThreadPool(2);
		CountDownLatch start = new CountDownLatch(1);
		List<Callable<Boolean>> attempts = new ArrayList<>();
		for (int i = 0; i < 2; i++) {
			attempts.add(() -> {
				start.await();
				try {
					service.approve(workspace, ada, suggestion, null);
					return true;
				}
				catch (ApiException e) {
					assertThat(e.getStatusCode()).isEqualTo(HttpStatus.CONFLICT);
					return false;
				}
			});
		}
		List<Future<Boolean>> outcomes = attempts.stream().map(pool::submit).toList();
		start.countDown();
		int won = 0;
		for (Future<Boolean> outcome : outcomes) {
			won += outcome.get() ? 1 : 0;
		}
		pool.shutdown();

		assertThat(won).isEqualTo(1);
		assertThat(count("decision")).isEqualTo(1);
		assertThat(auditTypes()).containsExactly("DECISION_APPROVED");
		assertThat(events.stream(SuggestionApproved.class).count()).isEqualTo(1);
	}

	@Test
	void aPersonWithoutTheRightRoleIsRefusedAndTheRefusalIsOnRecord() {
		when(guard.check(any(), any(), any()))
				.thenReturn(new ApprovalGuard.Decision(ApprovalGuard.Denial.INSUFFICIENT_PERMISSION));

		assertThatThrownBy(() -> service.approve(workspace, ada, suggestion, null)).satisfies(e -> {
			assertRefused(e, HttpStatus.FORBIDDEN);
			assertThat(((ApiException) e).getBody().getProperties()).containsEntry("reason", "INSUFFICIENT_PERMISSION");
		});

		assertThat(status()).isEqualTo(SuggestionStatus.PENDING);
		assertThat(count("decision")).isZero();
		assertThat(auditTypes()).containsExactly("DECISION_DENIED");
		AuditEntry denied = audit.findByWorkspaceIdOrderByIdAsc(workspaceId).get(0);
		assertThat(denied.getActor()).isEqualTo("ada");
		assertThat(denied.getPayload()).containsEntry("attempted", "APPROVED").containsEntry("reason",
				"INSUFFICIENT_PERMISSION");
		assertThat(events.stream(SuggestionApproved.class).toList()).isEmpty();
	}

	@Test
	void aSuggestionOfARepositoryThatLeftTheWorkspaceCannotBeDecided() {
		UUID orphan = pendingSuggestion(workspaceId, 999L);

		assertThatThrownBy(() -> service.approve(workspace, ada, orphan, null)).satisfies(e -> assertRefused(e,
				HttpStatus.FORBIDDEN));

		assertThat(suggestions.findByIdAndWorkspaceId(orphan, workspaceId).orElseThrow().getStatus())
				.isEqualTo(SuggestionStatus.PENDING);
		assertThat(auditTypes()).containsExactly("DECISION_DENIED");
	}

	@Test
	void aSuggestionOfAnotherWorkspaceIsNotFound() {
		UUID otherId = UUID.randomUUID();
		TenantFixtures.workspace(jdbc, otherId);
		UUID foreign = pendingSuggestion(otherId, REPO.githubRepoId());

		assertThatThrownBy(() -> service.approve(workspace, ada, foreign, null)).satisfies(e -> assertRefused(e,
				HttpStatus.NOT_FOUND));

		assertThat(suggestions.findByIdAndWorkspaceId(foreign, otherId).orElseThrow().getStatus())
				.isEqualTo(SuggestionStatus.PENDING);
		assertThat(count("audit_event")).isZero();
	}
}
