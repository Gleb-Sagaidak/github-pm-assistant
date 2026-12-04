package cz.cvut.pmassistant.agent.run;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.ArgumentMatchers.anyLong;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.reset;
import static org.mockito.Mockito.verifyNoInteractions;
import static org.mockito.Mockito.when;

import java.sql.Timestamp;
import java.time.Duration;
import java.time.Instant;
import java.util.ArrayList;
import java.util.List;
import java.util.Set;
import java.util.UUID;
import java.util.concurrent.Executor;

import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.data.jpa.test.autoconfigure.DataJpaTest;
import org.springframework.boot.jdbc.test.autoconfigure.AutoConfigureTestDatabase;
import org.springframework.boot.test.context.TestConfiguration;
import org.springframework.context.annotation.Bean;
import org.springframework.context.annotation.Import;
import org.springframework.core.task.TaskRejectedException;
import org.springframework.data.domain.PageRequest;
import org.springframework.http.HttpStatus;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.transaction.annotation.Propagation;
import org.springframework.transaction.annotation.Transactional;

import cz.cvut.pmassistant.agent.AgentLoop;
import cz.cvut.pmassistant.agent.AgentRunRecorder;
import cz.cvut.pmassistant.agent.FailureReason;
import cz.cvut.pmassistant.agent.persistence.AgentRun;
import cz.cvut.pmassistant.agent.persistence.AgentRunRepository;
import cz.cvut.pmassistant.agent.persistence.JpaAgentRunRecorder;
import cz.cvut.pmassistant.agent.persistence.PostgresTestConfig;
import cz.cvut.pmassistant.agent.persistence.RunStatus;
import cz.cvut.pmassistant.agent.quota.RunQuotaService;
import cz.cvut.pmassistant.agent.run.AgentRunService.Started;
import cz.cvut.pmassistant.agent.triage.TriageAgentFactory;
import cz.cvut.pmassistant.agent.triage.TriageTestSupport;
import cz.cvut.pmassistant.api.ApiException;
import cz.cvut.pmassistant.audit.persistence.AuditEntry;
import cz.cvut.pmassistant.audit.persistence.AuditEntryRepository;
import cz.cvut.pmassistant.suggestion.SuggestionService;
import cz.cvut.pmassistant.audit.persistence.JpaAuditLog;
import cz.cvut.pmassistant.config.AppProperties;
import cz.cvut.pmassistant.github.GitHubClients;
import cz.cvut.pmassistant.github.GitHubReader;
import cz.cvut.pmassistant.github.http.GitHubApiException;
import cz.cvut.pmassistant.github.model.Issue;
import cz.cvut.pmassistant.github.model.Label;
import cz.cvut.pmassistant.github.model.RepoRef;
import cz.cvut.pmassistant.llm.LlmClient;
import cz.cvut.pmassistant.llm.fake.ScriptedLlmClient;
import cz.cvut.pmassistant.llm.model.LlmRequest;
import cz.cvut.pmassistant.llm.model.LlmResponse;
import cz.cvut.pmassistant.llm.model.Usage;
import cz.cvut.pmassistant.tenant.CurrentUser;
import cz.cvut.pmassistant.tenant.WorkspaceRef;
import cz.cvut.pmassistant.tenant.labels.LabelRole;
import cz.cvut.pmassistant.tenant.labels.LabelSyncService;
import cz.cvut.pmassistant.tenant.labels.RepositoryLabel;
import cz.cvut.pmassistant.tenant.labels.RepositoryLabelRepository;
import cz.cvut.pmassistant.tenant.labels.RepositoryLabelService;
import cz.cvut.pmassistant.tenant.labels.RoleSource;
import cz.cvut.pmassistant.tenant.persistence.TenantFixtures;
import cz.cvut.pmassistant.tenant.persistence.WorkspaceRepo;
import cz.cvut.pmassistant.tenant.persistence.WorkspaceRepoRepository;

import tools.jackson.databind.JsonNode;
import tools.jackson.databind.json.JsonMapper;

/**
 * Starting a triage run against a real database: what is checked before a run is accepted, what is stored when it
 * is queued, and that a worker then runs it to the end. The model is scripted, GitHub is a mock, and the executor
 * is the test's own, which can run a task at once, hold it, or refuse it.
 */
@DataJpaTest
@AutoConfigureTestDatabase(replace = AutoConfigureTestDatabase.Replace.NONE)
@Import({ PostgresTestConfig.class, AgentRunServiceTest.Wiring.class, AgentRunService.class, TriageRunner.class,
		TriageAgentFactory.class, RunQuotaService.class, JpaAuditLog.class, RepositoryLabelService.class,
		LabelSyncService.class, JpaAgentRunRecorder.class, SuggestionService.class })
@Transactional(propagation = Propagation.NOT_SUPPORTED)
class AgentRunServiceTest {

	private static final Instant NOW = PostgresTestConfig.NOW;
	private static final JsonMapper JSON = JsonMapper.builder().build();
	private static final RepoRef REPO = new RepoRef(4242, "cvut-team", "pm");

	/** Hands out whatever model the current test has scripted. */
	static class SwitchableLlm implements LlmClient {

		volatile LlmClient delegate;

		@Override
		public LlmResponse chat(LlmRequest request) {
			return delegate.chat(request);
		}

		@Override
		public String model() {
			return "scripted";
		}
	}

	/** Runs a task at once, keeps it for later, or refuses it, as the test says. */
	static class TestExecutor implements Executor {

		final List<Runnable> held = new ArrayList<>();
		volatile boolean hold;
		volatile boolean reject;

		@Override
		public void execute(Runnable task) {
			if (reject) {
				throw new TaskRejectedException("The queue is full");
			}
			if (hold) {
				held.add(task);
			}
			else {
				task.run();
			}
		}

		void runHeld() {
			List<Runnable> tasks = List.copyOf(held);
			held.clear();
			tasks.forEach(Runnable::run);
		}
	}

	@TestConfiguration(proxyBeanMethods = false)
	static class Wiring {

		@Bean
		AppProperties appProperties() {
			return new AppProperties(
					new AppProperties.Github("1", "slug", "key.pem", "cid", "secret", null, "2026-03-10"),
					new AppProperties.Llm("http://localhost:11434/v1", null, "model"),
					new AppProperties.Defaults(1_000_000, 2, Duration.ofMinutes(15)),
					new AppProperties.Triage(new AppProperties.Limits(10, Duration.ofSeconds(90), 60_000,
							Duration.ofSeconds(30), 4096)));
		}

		@Bean
		GitHubClients gitHubClients() {
			return mock(GitHubClients.class);
		}

		@Bean
		SwitchableLlm llm() {
			return new SwitchableLlm();
		}

		@Bean
		AgentLoop agentLoop(LlmClient llm, AgentRunRecorder recorder) {
			return new AgentLoop(llm, recorder);
		}

		@Bean(name = "agentRunExecutor")
		TestExecutor agentRunExecutor() {
			return new TestExecutor();
		}
	}

	@Autowired
	AgentRunService service;
	@Autowired
	AgentRunRepository runs;
	@Autowired
	WorkspaceRepoRepository repos;
	@Autowired
	RepositoryLabelRepository labels;
	@Autowired
	AuditEntryRepository audit;
	@Autowired
	GitHubClients clients;
	@Autowired
	SwitchableLlm llm;
	@Autowired
	TestExecutor executor;
	@Autowired
	JdbcTemplate jdbc;

	private final GitHubReader reader = mock(GitHubReader.class);
	private final UUID workspaceId = UUID.randomUUID();
	private WorkspaceRef workspace;
	private CurrentUser ada;
	private WorkspaceRepo repo;
	private final List<Label> onGitHub = new ArrayList<>();

	@BeforeEach
	void aWorkspaceWithAConfirmedRepositoryAndAnIssue() {
		UUID owner = TenantFixtures.workspace(jdbc, workspaceId);
		ada = new CurrentUser(owner, 5001, "ada");
		long installation = jdbc.queryForObject("""
				select i.github_installation_id from workspace w
				join github_installation i on i.id = w.installation_id where w.id = ?""", Long.class, workspaceId);
		workspace = new WorkspaceRef(workspaceId, installation, Set.of(REPO), null);

		repo = repos.save(WorkspaceRepo.connect(workspaceId, REPO, NOW));
		role(1, "bug", LabelRole.CATEGORY, null);
		role(2, "feature", LabelRole.CATEGORY, null);
		role(3, "high", LabelRole.PRIORITY, 1);
		role(4, "low", LabelRole.PRIORITY, 2);
		role(5, "area: backend", LabelRole.TOPIC, null);
		repo.confirmLabels(NOW);
		repos.save(repo);

		// The context is shared by the tests, and one of them leaves the mock set to fail.
		reset(clients);
		when(clients.readerFor(anyLong())).thenReturn(reader);
		when(reader.listLabels(REPO)).thenAnswer(call -> List.copyOf(onGitHub));
		Issue issue = TriageTestSupport.issue(12, "Login crashes", "With an empty password.");
		when(reader.getIssue(REPO, 12)).thenReturn(issue);
		when(reader.listIssues(any(), any(), any())).thenReturn(List.of(issue));
		when(reader.listCollaborators(REPO)).thenReturn(List.of(TriageTestSupport.user("alice")));

		executor.hold = false;
		executor.reject = false;
		executor.held.clear();
		llm.delegate = ScriptedLlmClient.of(submit("bug", "high"));
	}

	@AfterEach
	void cleanTables() {
		TenantFixtures.cleanSuggestions(jdbc);
		jdbc.execute("delete from agent_step");
		jdbc.execute("delete from agent_run");
		TenantFixtures.clean(jdbc);
	}

	private void role(long githubId, String name, LabelRole role, Integer rank) {
		Label label = new Label(githubId, name, "ededed", "About " + name);
		onGitHub.add(label);
		RepositoryLabel stored = RepositoryLabel.seen(repo.getId(), label, NOW);
		stored.assign(role, RoleSource.USER, "About " + name, rank);
		labels.save(stored);
	}

	private static LlmResponse submit(String category, String priority) {
		return LlmResponse.ofToolCall("s", "submit_triage_suggestion", JSON.readTree("""
				{"issue_number": 12,
				 "category": {"value": "%s", "justification": "It crashes."},
				 "labels": [],
				 "priority": {"value": "%s", "justification": "Login is blocked."},
				 "assignee": {"value": null, "justification": "Nobody clearly fits."},
				 "evidence_issue_numbers": []}""".formatted(category, priority)), new Usage(100, 20, 0));
	}

	private AgentRun run(Started started) {
		return runs.findByIdAndWorkspaceId(started.runId(), workspaceId).orElseThrow();
	}

	private int runCount() {
		return jdbc.queryForObject("select count(*) from agent_run", Integer.class);
	}

	@Test
	void aRunIsQueuedWithTheStateOfTheIssueAndThenRunToTheEndByAWorker() {
		executor.hold = true;

		Started started = service.startTriage(workspace, ada, 4242, 12);

		assertThat(started.alreadyRunning()).isFalse();
		AgentRun queued = run(started);
		assertThat(queued.getStatus()).isEqualTo(RunStatus.QUEUED);
		assertThat(queued.getAgent()).isEqualTo("triage");
		assertThat(queued.getIssueNumber()).isEqualTo(12);
		assertThat(queued.getGithubRepoId()).isEqualTo(4242L);
		assertThat(queued.getTriggeredBy()).isEqualTo(ada.appUserId());
		JsonNode input = queued.getInput();
		assertThat(input.get("repository").asString()).isEqualTo("cvut-team/pm");
		assertThat(input.at("/snapshot/title").asString()).isEqualTo("Login crashes");
		assertThat(input.at("/snapshot/state").asString()).isEqualTo("open");
		assertThat(executor.held).hasSize(1);

		executor.runHeld();

		AgentRun done = run(started);
		assertThat(done.getStatus()).isEqualTo(RunStatus.COMPLETED);
		assertThat(done.getFinalOutput().at("/category/value").asString()).isEqualTo("bug");
		assertThat(done.getInputTokens()).isEqualTo(100);
		assertThat(done.getSteps()).isEqualTo(1);
		assertThat(runCount()).isEqualTo(1);
		// What the run asked for is now a suggestion that waits for a decision, planned against the stored snapshot.
		assertThat(jdbc.queryForMap("select status, issue_number, github_repo_id from suggestion where run_id = ?",
				started.runId())).containsEntry("status", "PENDING").containsEntry("issue_number", 12)
				.containsEntry("github_repo_id", 4242L);
		assertThat(audit.findByWorkspaceIdOrderByIdAsc(workspaceId)).extracting(AuditEntry::getType)
				.contains("SUGGESTION_CREATED");
	}

	@Test
	void whenAWorkerIsFreeTheRunIsAlreadyDoneWhenTheCallReturns() {
		Started started = service.startTriage(workspace, ada, 4242, 12);

		assertThat(run(started).getStatus()).isEqualTo(RunStatus.COMPLETED);
	}

	@Test
	void aRunAlreadyInProgressForTheSameIssueIsReturnedInsteadOfAnotherOne() {
		executor.hold = true;

		Started first = service.startTriage(workspace, ada, 4242, 12);
		Started second = service.startTriage(workspace, ada, 4242, 12);

		assertThat(second.runId()).isEqualTo(first.runId());
		assertThat(second.alreadyRunning()).isTrue();
		assertThat(executor.held).hasSize(1);
		assertThat(runCount()).isEqualTo(1);

		executor.runHeld();
		llm.delegate = ScriptedLlmClient.of(submit("bug", "low"));
		Started third = service.startTriage(workspace, ada, 4242, 12);

		assertThat(third.runId()).as("the first one is over").isNotEqualTo(first.runId());
		assertThat(third.alreadyRunning()).isFalse();
	}

	@Test
	void anInvalidSuggestionFailsTheRunAndLeavesNoResult() {
		llm.delegate = ScriptedLlmClient.of(submit("type/bug", "high"), submit("type/bug", "high"));

		AgentRun failed = run(service.startTriage(workspace, ada, 4242, 12));

		assertThat(failed.getStatus()).isEqualTo(RunStatus.FAILED);
		assertThat(failed.getFailureReason()).isEqualTo(FailureReason.INVALID_FINAL_ANSWER);
		assertThat(failed.getFinalOutput()).isNull();
	}

	@Test
	void labelsAreLoadedAgainAtTheStartAndTheRunKeepsThemAsTheyWere() {
		onGitHub.removeIf(label -> label.name().equals("feature"));
		onGitHub.add(new Label(6, "wontfix", "ffffff", "Will not be fixed"));
		ScriptedLlmClient scripted = ScriptedLlmClient.of(submit("bug", "high"));
		llm.delegate = scripted;

		service.startTriage(workspace, ada, 4242, 12);

		List<RepositoryLabel> stored = labels.findByWorkspaceRepositoryId(repo.getId());
		assertThat(stored).filteredOn(label -> label.getName().equals("feature")).singleElement()
				.satisfies(label -> assertThat(label.isRemoved()).isTrue());
		assertThat(stored).filteredOn(label -> label.getName().equals("wontfix")).singleElement()
				.satisfies(label -> assertThat(label.getRole()).as("new labels have no role").isNull());
		JsonNode categories = scripted.lastRequest().tools().getLast().inputSchema()
				.at("/properties/category/properties/value/enum");
		assertThat(categories).extracting(JsonNode::asString).containsExactly("bug");
	}

	@Test
	void aRepositoryWhoseLabelRolesAreNotConfirmedIsRefusedBeforeAnythingIsAsked() {
		repo.withdrawLabelConfirmation();
		repos.save(repo);

		assertThatThrownBy(() -> service.startTriage(workspace, ada, 4242, 12)).isInstanceOf(ApiException.class)
				.hasFieldOrPropertyWithValue("statusCode", HttpStatus.CONFLICT).hasMessageContaining("cvut-team/pm");
		assertThat(runCount()).isZero();
		verifyNoInteractions(reader);
	}

	@Test
	void aRepositoryThatIsNotInTheWorkspaceIsNotFound() {
		assertThatThrownBy(() -> service.startTriage(workspace, ada, 9999, 12)).isInstanceOf(ApiException.class)
				.hasFieldOrPropertyWithValue("statusCode", HttpStatus.NOT_FOUND);
		assertThat(runCount()).isZero();
	}

	@Test
	void aWorkspaceOverItsLimitIsRefusedWithTheReasonAndNoRunIsCreated() {
		for (int i = 0; i < 2; i++) {
			jdbc.update("""
					insert into agent_run (id, workspace_id, agent, trigger_source, status, started_at, model)
					values (?, ?, 'triage', 'MANUAL', 'RUNNING', ?, 'm')""", UUID.randomUUID(), workspaceId,
					Timestamp.from(NOW.minusSeconds(60)));
		}

		assertThatThrownBy(() -> service.startTriage(workspace, ada, 4242, 12))
				.isInstanceOfSatisfying(ApiException.class,
						e -> assertThat(e.getBody().getProperties()).containsEntry("reason", "TOO_MANY_RUNS"))
				.hasFieldOrPropertyWithValue("statusCode", HttpStatus.TOO_MANY_REQUESTS).hasMessageContaining("2 runs");
		assertThat(runCount()).isEqualTo(2);
		assertThat(audit.findByWorkspaceIdOrderByIdAsc(workspaceId)).singleElement()
				.satisfies(entry -> assertThat(entry.getType()).isEqualTo("RUN_REJECTED"));
	}

	@Test
	void aPullRequestAndAMissingIssueAreRefusedAndNoRunIsCreated() {
		when(reader.getIssue(REPO, 7)).thenReturn(TriageTestSupport.pullRequest(7));
		when(reader.getIssue(REPO, 99)).thenThrow(new GitHubApiException.NotFound("Not Found", "GET", "/issues/99", "r"));

		assertThatThrownBy(() -> service.startTriage(workspace, ada, 4242, 7)).isInstanceOf(ApiException.class)
				.hasFieldOrPropertyWithValue("statusCode", HttpStatus.BAD_REQUEST).hasMessageContaining("pull request");
		assertThatThrownBy(() -> service.startTriage(workspace, ada, 4242, 99)).isInstanceOf(ApiException.class)
				.hasFieldOrPropertyWithValue("statusCode", HttpStatus.NOT_FOUND).hasMessageContaining("no issue #99");
		assertThat(runCount()).isZero();
	}

	@Test
	void whenNoWorkerCanTakeTheRunItIsMarkedFailedAndTheCallerToldSo() {
		executor.reject = true;

		assertThatThrownBy(() -> service.startTriage(workspace, ada, 4242, 12)).isInstanceOf(ApiException.class)
				.hasFieldOrPropertyWithValue("statusCode", HttpStatus.SERVICE_UNAVAILABLE);

		AgentRun run = runs.findByWorkspaceIdOrderByStartedAtDesc(workspaceId, PageRequest.of(0, 5))
				.get(0);
		assertThat(run.getStatus()).isEqualTo(RunStatus.FAILED);
		assertThat(run.getFailureReason()).isEqualTo(FailureReason.INTERNAL_ERROR);
	}

	@Test
	void aRunThatCannotBeSetUpEndsAsFailedInsteadOfStayingQueued() {
		executor.hold = true;
		Started started = service.startTriage(workspace, ada, 4242, 12);
		when(clients.readerFor(anyLong())).thenThrow(new IllegalStateException("no private key"));

		executor.runHeld();

		AgentRun run = run(started);
		assertThat(run.getStatus()).isEqualTo(RunStatus.FAILED);
		assertThat(run.getFailureDetail()).contains("no private key");
	}
}
