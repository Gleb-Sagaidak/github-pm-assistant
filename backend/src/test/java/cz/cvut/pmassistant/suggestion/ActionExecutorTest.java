package cz.cvut.pmassistant.suggestion;

import static cz.cvut.pmassistant.agent.triage.TriageTestSupport.REPO;
import static cz.cvut.pmassistant.agent.triage.TriageTestSupport.issue;
import static cz.cvut.pmassistant.agent.triage.TriageTestSupport.label;
import static org.assertj.core.api.Assertions.assertThat;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.ArgumentMatchers.anyInt;
import static org.mockito.ArgumentMatchers.anyList;
import static org.mockito.Mockito.inOrder;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.never;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.verifyNoInteractions;
import static org.mockito.Mockito.when;

import java.sql.Timestamp;
import java.time.Clock;
import java.util.List;
import java.util.Map;
import java.util.Set;
import java.util.UUID;
import java.util.concurrent.Executor;
import java.util.concurrent.RejectedExecutionException;

import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.mockito.InOrder;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.data.jpa.test.autoconfigure.DataJpaTest;
import org.springframework.boot.jdbc.test.autoconfigure.AutoConfigureTestDatabase;
import org.springframework.boot.test.context.TestConfiguration;
import org.springframework.context.ApplicationEventPublisher;
import org.springframework.context.annotation.Bean;
import org.springframework.context.annotation.Import;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.test.context.bean.override.mockito.MockitoBean;
import org.springframework.transaction.PlatformTransactionManager;
import org.springframework.transaction.annotation.Propagation;
import org.springframework.transaction.annotation.Transactional;
import org.springframework.transaction.support.TransactionTemplate;

import cz.cvut.pmassistant.agent.AgentRunRecorder.RunStart;
import cz.cvut.pmassistant.agent.persistence.AgentRun;
import cz.cvut.pmassistant.agent.persistence.AgentRunRepository;
import cz.cvut.pmassistant.agent.persistence.PostgresTestConfig;
import cz.cvut.pmassistant.agent.triage.IssueSnapshot;
import cz.cvut.pmassistant.audit.AuditLog;
import cz.cvut.pmassistant.audit.persistence.AuditEntry;
import cz.cvut.pmassistant.audit.persistence.AuditEntryRepository;
import cz.cvut.pmassistant.audit.persistence.JpaAuditLog;
import cz.cvut.pmassistant.github.GitHubClients;
import cz.cvut.pmassistant.github.GitHubReader;
import cz.cvut.pmassistant.github.GitHubWriter;
import cz.cvut.pmassistant.github.http.GitHubApiException;
import cz.cvut.pmassistant.github.model.Issue;
import cz.cvut.pmassistant.suggestion.persistence.ActionResultRepository;
import cz.cvut.pmassistant.suggestion.persistence.Suggestion;
import cz.cvut.pmassistant.suggestion.persistence.SuggestionRepository;
import cz.cvut.pmassistant.suggestion.persistence.SuggestedAction;
import cz.cvut.pmassistant.suggestion.persistence.SuggestedActionRepository;
import cz.cvut.pmassistant.tenant.WorkspaceRef;
import cz.cvut.pmassistant.tenant.persistence.TenantFixtures;

import tools.jackson.databind.json.JsonMapper;

/**
 * Carrying out approved suggestions, in a real Postgres with GitHub mocked: the issue is checked before anything is
 * written, every action leaves a result and an event, and nothing is written for a suggestion that was not approved,
 * is stale, or asks for a label that is gone.
 */
@DataJpaTest
@AutoConfigureTestDatabase(replace = AutoConfigureTestDatabase.Replace.NONE)
@Import({ PostgresTestConfig.class, ActionExecutor.class, JpaAuditLog.class, ActionExecutorTest.SameThread.class })
@Transactional(propagation = Propagation.NOT_SUPPORTED)
class ActionExecutorTest {

	/** The worker of the application, replaced by the calling thread so the tests need no waiting. */
	@TestConfiguration(proxyBeanMethods = false)
	static class SameThread {

		@Bean(name = "suggestionExecutor")
		Executor suggestionExecutor() {
			return Runnable::run;
		}
	}

	private static final JsonMapper JSON = JsonMapper.shared();

	@Autowired
	ActionExecutor executor;
	@Autowired
	SuggestionRepository suggestions;
	@Autowired
	SuggestedActionRepository actions;
	@Autowired
	AgentRunRepository runs;
	@Autowired
	AuditEntryRepository audit;
	@Autowired
	JdbcTemplate jdbc;
	@Autowired
	ApplicationEventPublisher events;
	@Autowired
	PlatformTransactionManager transactionManager;
	@MockitoBean
	GitHubClients clients;

	private final GitHubReader reader = mock(GitHubReader.class);
	private final GitHubWriter writer = mock(GitHubWriter.class);
	private final UUID workspaceId = UUID.randomUUID();
	private final WorkspaceRef workspace = new WorkspaceRef(workspaceId, 11, Set.of(REPO), null);
	private final Issue onGitHub = issue(12, "Crash", "Body", List.of("feature"), List.of(), 0);

	@BeforeEach
	void gitHubShowsTheIssueAsItWas() {
		TenantFixtures.workspace(jdbc, workspaceId);
		when(clients.readerFor(11)).thenReturn(reader);
		when(clients.writerFor(11)).thenReturn(writer);
		when(reader.getIssue(REPO, 12)).thenReturn(onGitHub);
		when(reader.listLabels(REPO)).thenReturn(List.of(label("bug"), label("feature"), label("high")));
	}

	@AfterEach
	void cleanTables() {
		TenantFixtures.cleanSuggestions(jdbc);
		jdbc.execute("delete from agent_run");
		TenantFixtures.clean(jdbc);
	}

	/** An approved suggestion over the issue as {@code seen}, with one action of each given type. */
	private UUID approved(IssueSnapshot seen, ActionType... types) {
		return suggestion(seen, SuggestionStatus.APPROVED, types);
	}

	private UUID suggestion(IssueSnapshot seen, SuggestionStatus status, ActionType... types) {
		UUID run = UUID.randomUUID();
		runs.save(AgentRun.started(new RunStart(run, workspaceId, 4242L, null, "triage", "MANUAL", null, "model",
				PostgresTestConfig.NOW)));
		Suggestion suggestion = suggestions.save(Suggestion.pending(workspaceId, 4242L, run, "triage", 12,
				JSON.valueToTree(seen), seen.hash(), JSON.createObjectNode(), null, PostgresTestConfig.NOW));
		int seq = 0;
		for (ActionType type : types) {
			actions.save(SuggestedAction.of(suggestion.getId(), ++seq, type, 12,
					JSON.createObjectNode().put("value", valueOf(type, seq)), "reason " + seq));
		}
		if (status != SuggestionStatus.PENDING) {
			suggestions.decide(suggestion.getId(), workspaceId, SuggestionStatus.PENDING, status, PostgresTestConfig.NOW);
		}
		return suggestion.getId();
	}

	/** The values the tests use: ADD gets "bug" or "high", REMOVE gets "feature", SET gets "alice". */
	private static String valueOf(ActionType type, int seq) {
		return switch (type) {
			case ADD_LABEL -> seq == 1 ? "bug" : "high";
			case REMOVE_LABEL -> "feature";
			case SET_ASSIGNEE -> "alice";
		};
	}

	private IssueSnapshot seen() {
		return IssueSnapshot.from(onGitHub);
	}

	private SuggestionStatus status(UUID id) {
		return suggestions.findByIdAndWorkspaceId(id, workspaceId).orElseThrow().getStatus();
	}

	private List<String> events() {
		return audit.findByWorkspaceIdOrderByIdAsc(workspaceId).stream().map(AuditEntry::getType).toList();
	}

	private List<Map<String, Object>> results(UUID suggestion) {
		return jdbc.queryForList("""
				select a.seq, r.status, r.github_request_id, r.detail from action_result r
				join suggested_action a on a.id = r.action_id where a.suggestion_id = ? order by a.seq""", suggestion);
	}

	@Test
	void everyActionIsCarriedOutInOrderAndTheSuggestionIsApplied() {
		when(writer.addLabels(REPO, 12, List.of("bug"))).thenReturn("REQ-1");
		when(writer.removeLabel(REPO, 12, "feature")).thenReturn("REQ-2");
		when(writer.addAssignees(REPO, 12, List.of("alice"))).thenReturn("REQ-3");
		UUID id = approved(seen(), ActionType.ADD_LABEL, ActionType.REMOVE_LABEL, ActionType.SET_ASSIGNEE);

		executor.execute(workspace, id);

		assertThat(status(id)).isEqualTo(SuggestionStatus.APPLIED);
		assertThat(suggestions.findByIdAndWorkspaceId(id, workspaceId).orElseThrow().getAppliedAt()).isNotNull();
		InOrder order = inOrder(writer);
		order.verify(writer).addLabels(REPO, 12, List.of("bug"));
		order.verify(writer).removeLabel(REPO, 12, "feature");
		order.verify(writer).addAssignees(REPO, 12, List.of("alice"));
		assertThat(results(id)).extracting(row -> row.get("status")).containsExactly("APPLIED", "APPLIED", "APPLIED");
		assertThat(results(id)).extracting(row -> row.get("github_request_id")).containsExactly("REQ-1", "REQ-2",
				"REQ-3");
		assertThat(events()).containsExactly("ACTION_APPLIED", "ACTION_APPLIED", "ACTION_APPLIED", "SUGGESTION_APPLIED");
		assertThat(audit.findByWorkspaceIdOrderByIdAsc(workspaceId).get(0).getPayload())
				.containsEntry("githubRequestId", "REQ-1").containsEntry("value", "bug");
	}

	@Test
	void anActionThatIsAlreadyTrueIsSkippedAndNothingIsSentForIt() {
		Issue withBug = issue(12, "Crash", "Body", List.of("bug", "feature"), List.of(), 0);
		when(reader.getIssue(REPO, 12)).thenReturn(withBug);
		UUID id = approved(IssueSnapshot.from(withBug), ActionType.ADD_LABEL, ActionType.REMOVE_LABEL);
		when(writer.removeLabel(REPO, 12, "feature")).thenReturn("REQ-2");

		executor.execute(workspace, id);

		assertThat(status(id)).isEqualTo(SuggestionStatus.APPLIED);
		verify(writer, never()).addLabels(any(), anyInt(), anyList());
		assertThat(results(id)).extracting(row -> row.get("status")).containsExactly("SKIPPED", "APPLIED");
		assertThat(events()).containsExactly("ACTION_SKIPPED", "ACTION_APPLIED", "SUGGESTION_APPLIED");
	}

	@Test
	void anIssueThatChangedSinceTheAgentLookedMakesTheSuggestionStaleAndNothingIsWritten() {
		UUID id = approved(seen(), ActionType.ADD_LABEL, ActionType.SET_ASSIGNEE);
		when(reader.getIssue(REPO, 12)).thenReturn(issue(12, "Crash", "Body", List.of("feature", "wontfix"),
				List.of("mallory"), 0));

		executor.execute(workspace, id);

		assertThat(status(id)).isEqualTo(SuggestionStatus.FAILED);
		verify(clients, never()).writerFor(11);
		verifyNoInteractions(writer);
		assertThat(results(id)).isEmpty();
		assertThat(events()).containsExactly("SUGGESTION_STALE");
		assertThat(audit.findByWorkspaceIdOrderByIdAsc(workspaceId).get(0).getPayload()).containsEntry("changed",
				List.of("labels", "assignees"));
	}

	@Test
	void aLabelThatWasDeletedFromTheRepositoryIsNotCreatedAgain() {
		when(reader.listLabels(REPO)).thenReturn(List.of(label("feature")));
		UUID id = approved(seen(), ActionType.ADD_LABEL, ActionType.SET_ASSIGNEE);

		executor.execute(workspace, id);

		assertThat(status(id)).isEqualTo(SuggestionStatus.FAILED);
		verifyNoInteractions(writer);
		assertThat(results(id)).extracting(row -> row.get("status")).containsExactly("FAILED");
		assertThat(results(id).get(0).get("detail").toString()).contains("no longer exists");
		assertThat(events()).containsExactly("ACTION_FAILED", "SUGGESTION_FAILED");
	}

	private static GitHubApiException failure(String requestId) {
		return new GitHubApiException.Transient("boom", "POST", "/repos/cvut-team/pm/issues/12", 502, requestId, null);
	}

	@Test
	void aFailureOfGitHubStopsTheSuggestionTakesBackWhatWasDoneAndLeavesTheTraceOfTheRequest() {
		when(writer.addLabels(REPO, 12, List.of("bug"))).thenReturn("REQ-1");
		when(writer.removeLabel(REPO, 12, "feature")).thenThrow(failure("REQ-9"));
		UUID id = approved(seen(), ActionType.ADD_LABEL, ActionType.REMOVE_LABEL, ActionType.SET_ASSIGNEE);

		executor.execute(workspace, id);

		assertThat(status(id)).isEqualTo(SuggestionStatus.FAILED);
		verify(writer, never()).addAssignees(any(), anyInt(), anyList());
		verify(writer).removeLabel(REPO, 12, "bug");
		assertThat(results(id)).extracting(row -> row.get("status")).containsExactly("REVERTED", "FAILED");
		assertThat(events()).containsExactly("ACTION_APPLIED", "ACTION_FAILED", "EXTERNAL_API_ERROR", "ACTION_REVERTED",
				"SUGGESTION_FAILED");
		List<AuditEntry> chain = audit.findByWorkspaceIdOrderByIdAsc(workspaceId);
		assertThat(chain.get(2).getPayload()).containsEntry("service", "github").containsEntry("status", 502)
				.containsEntry("githubRequestId", "REQ-9");
		assertThat(chain.get(4).getPayload()).containsEntry("manualCheck", false)
				.containsEntry("takenBack", List.of(1)).containsEntry("notTakenBack", List.of());
	}

	@Test
	void whatWasDoneIsTakenBackNewestFirstARemovedLabelIsPutBackAndAnAssigneeIsUnassigned() {
		when(writer.addLabels(REPO, 12, List.of("high"))).thenThrow(failure("REQ-9"));
		UUID id = approved(seen(), ActionType.REMOVE_LABEL, ActionType.SET_ASSIGNEE, ActionType.ADD_LABEL);

		executor.execute(workspace, id);

		InOrder order = inOrder(writer);
		order.verify(writer).removeLabel(REPO, 12, "feature");
		order.verify(writer).addAssignees(REPO, 12, List.of("alice"));
		order.verify(writer).addLabels(REPO, 12, List.of("high"));
		order.verify(writer).removeAssignees(REPO, 12, List.of("alice"));
		order.verify(writer).addLabels(REPO, 12, List.of("feature"));
		assertThat(results(id)).extracting(row -> row.get("status")).containsExactly("REVERTED", "REVERTED", "FAILED");
		assertThat(status(id)).isEqualTo(SuggestionStatus.FAILED);
	}

	@Test
	void anActionThatCannotBeTakenBackIsLeftOnRecordAndTheSuggestionAsksForAManualCheck() {
		when(writer.addLabels(REPO, 12, List.of("bug"))).thenReturn("REQ-1");
		when(writer.addAssignees(REPO, 12, List.of("alice"))).thenThrow(failure("REQ-8"));
		when(writer.removeLabel(REPO, 12, "bug")).thenThrow(failure("REQ-9"));
		UUID id = approved(seen(), ActionType.ADD_LABEL, ActionType.REMOVE_LABEL, ActionType.SET_ASSIGNEE);

		executor.execute(workspace, id);

		assertThat(status(id)).isEqualTo(SuggestionStatus.FAILED);
		assertThat(results(id)).extracting(row -> row.get("status")).containsExactly("APPLIED", "REVERTED", "FAILED");
		List<AuditEntry> chain = audit.findByWorkspaceIdOrderByIdAsc(workspaceId);
		assertThat(chain.get(chain.size() - 1).getType()).isEqualTo("SUGGESTION_FAILED");
		assertThat(chain.get(chain.size() - 1).getPayload()).containsEntry("manualCheck", true)
				.containsEntry("takenBack", List.of(2)).containsEntry("notTakenBack", List.of(1));
	}

	@Test
	void aLabelThatWasDeletedMeanwhileCannotBePutBackAndSoNeedsAManualCheck() {
		when(writer.addAssignees(REPO, 12, List.of("alice"))).thenThrow(failure("REQ-8"));
		UUID id = approved(seen(), ActionType.REMOVE_LABEL, ActionType.SET_ASSIGNEE);
		when(reader.listLabels(REPO)).thenReturn(List.of(label("bug")));

		executor.execute(workspace, id);

		verify(writer, never()).addLabels(any(), anyInt(), anyList());
		assertThat(results(id)).extracting(row -> row.get("status")).containsExactly("APPLIED", "FAILED");
		List<AuditEntry> chain = audit.findByWorkspaceIdOrderByIdAsc(workspaceId);
		assertThat(chain.get(chain.size() - 1).getPayload()).containsEntry("manualCheck", true)
				.containsEntry("notTakenBack", List.of(1));
	}

	@Test
	void aSuggestionLeftApprovedByAStopIsFailedAtStartUpWithAdviceToCheckByHand() {
		UUID interrupted = approved(seen(), ActionType.ADD_LABEL);
		UUID justApproved = approved(seen(), ActionType.ADD_LABEL);
		UUID pending = suggestion(seen(), SuggestionStatus.PENDING, ActionType.ADD_LABEL);
		jdbc.update("update suggestion set decided_at = ? where id = ?",
				Timestamp.from(PostgresTestConfig.NOW.plusSeconds(7200)), justApproved);

		executor.failInterrupted(PostgresTestConfig.NOW.plusSeconds(3600));

		assertThat(status(interrupted)).isEqualTo(SuggestionStatus.FAILED);
		assertThat(status(justApproved)).isEqualTo(SuggestionStatus.APPROVED);
		assertThat(status(pending)).isEqualTo(SuggestionStatus.PENDING);
		assertThat(events()).containsExactly("SUGGESTION_FAILED");
		assertThat(audit.findByWorkspaceIdOrderByIdAsc(workspaceId).get(0).getPayload()).containsEntry("manualCheck",
				true);
		verifyNoInteractions(writer);
	}

	@Test
	void whenGitHubCannotBeAskedAboutTheIssueNothingIsWritten() {
		when(reader.getIssue(REPO, 12)).thenThrow(new GitHubApiException.Transient("down", "GET",
				"/repos/cvut-team/pm/issues/12", 503, null, null));
		UUID id = approved(seen(), ActionType.ADD_LABEL);

		executor.execute(workspace, id);

		assertThat(status(id)).isEqualTo(SuggestionStatus.FAILED);
		verifyNoInteractions(writer);
		assertThat(events()).containsExactly("EXTERNAL_API_ERROR", "SUGGESTION_FAILED");
	}

	@Test
	void aSuggestionThatIsNotApprovedIsLeftAlone() {
		UUID pending = suggestion(seen(), SuggestionStatus.PENDING, ActionType.ADD_LABEL);
		UUID rejected = suggestion(seen(), SuggestionStatus.REJECTED, ActionType.ADD_LABEL);

		executor.execute(workspace, pending);
		executor.execute(workspace, rejected);

		assertThat(status(pending)).isEqualTo(SuggestionStatus.PENDING);
		assertThat(status(rejected)).isEqualTo(SuggestionStatus.REJECTED);
		verifyNoInteractions(reader, writer);
	}

	@Test
	void executingTwiceCarriesEveryActionOutOnce() {
		UUID id = approved(seen(), ActionType.ADD_LABEL);

		executor.execute(workspace, id);
		executor.execute(workspace, id);

		verify(writer).addLabels(REPO, 12, List.of("bug"));
		assertThat(results(id)).hasSize(1);
		assertThat(events()).containsExactly("ACTION_APPLIED", "SUGGESTION_APPLIED");
	}

	@Test
	void anApprovalStartsTheExecutionOnlyAfterItsTransactionIsCommitted() {
		UUID id = approved(seen(), ActionType.ADD_LABEL);

		new TransactionTemplate(transactionManager).executeWithoutResult(tx -> {
			events.publishEvent(new SuggestionApproved(id, workspace));
			verifyNoInteractions(writer);
		});

		verify(writer).addLabels(REPO, 12, List.of("bug"));
		assertThat(status(id)).isEqualTo(SuggestionStatus.APPLIED);
	}

	@Test
	void anApprovalThatRollsBackWritesNothing() {
		UUID id = approved(seen(), ActionType.ADD_LABEL);

		new TransactionTemplate(transactionManager).executeWithoutResult(tx -> {
			events.publishEvent(new SuggestionApproved(id, workspace));
			tx.setRollbackOnly();
		});

		verifyNoInteractions(writer);
		assertThat(status(id)).isEqualTo(SuggestionStatus.APPROVED);
	}

	@Test
	void aSuggestionThatNoWorkerCanTakeEndsAsFailed() {
		Executor refusing = command -> {
			throw new RejectedExecutionException("full");
		};
		ActionExecutor noWorker = new ActionExecutor(suggestions, actions,
				mock(ActionResultRepository.class),
				mock(AuditLog.class), clients, refusing,
				transactionManager, Clock.systemUTC());
		UUID id = approved(seen(), ActionType.ADD_LABEL);

		noWorker.onApproved(new SuggestionApproved(id, workspace));

		assertThat(status(id)).isEqualTo(SuggestionStatus.FAILED);
		verifyNoInteractions(writer);
	}
}
