package cz.cvut.pmassistant.agent.run;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.ArgumentMatchers.anyLong;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.reset;
import static org.mockito.Mockito.when;

import java.sql.Timestamp;
import java.time.Instant;
import java.util.ArrayList;
import java.util.List;
import java.util.Map;
import java.util.Set;
import java.util.UUID;

import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.data.jpa.test.autoconfigure.DataJpaTest;
import org.springframework.boot.jdbc.test.autoconfigure.AutoConfigureTestDatabase;
import org.springframework.context.annotation.Import;
import org.springframework.http.HttpStatus;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.transaction.annotation.Propagation;
import org.springframework.transaction.annotation.Transactional;

import cz.cvut.pmassistant.agent.FailureReason;
import cz.cvut.pmassistant.agent.persistence.JpaAgentRunRecorder;
import cz.cvut.pmassistant.agent.persistence.PostgresTestConfig;
import cz.cvut.pmassistant.agent.quota.RunQuotaService;
import cz.cvut.pmassistant.agent.triage.LabelRoleSuggester;
import cz.cvut.pmassistant.agent.triage.TriageTestSupport;
import cz.cvut.pmassistant.api.ApiException;
import cz.cvut.pmassistant.audit.persistence.AuditEntry;
import cz.cvut.pmassistant.audit.persistence.AuditEntryRepository;
import cz.cvut.pmassistant.audit.persistence.JpaAuditLog;
import cz.cvut.pmassistant.github.GitHubClients;
import cz.cvut.pmassistant.github.GitHubReader;
import cz.cvut.pmassistant.github.model.Label;
import cz.cvut.pmassistant.github.model.RepoRef;
import cz.cvut.pmassistant.llm.fake.ScriptedLlmClient;
import cz.cvut.pmassistant.llm.model.ContentPart;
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

import tools.jackson.databind.json.JsonMapper;

/**
 * The first draft of the label roles, against a real database: what is stored, what is left alone, what the
 * model is shown, and that a run which gives nothing changes nothing.
 */
@DataJpaTest
@AutoConfigureTestDatabase(replace = AutoConfigureTestDatabase.Replace.NONE)
@Import({ PostgresTestConfig.class, AgentRunServiceTest.Wiring.class, SuggestRolesService.class,
		LabelRoleSuggester.class, RunQuotaService.class, JpaAuditLog.class, RepositoryLabelService.class,
		LabelSyncService.class, JpaAgentRunRecorder.class })
@Transactional(propagation = Propagation.NOT_SUPPORTED)
class SuggestRolesServiceTest {

	private static final Instant NOW = PostgresTestConfig.NOW;
	private static final JsonMapper JSON = JsonMapper.builder().build();
	private static final RepoRef REPO = new RepoRef(4242, "cvut-team", "pm");
	private static final String[] NAMES = { "bug", "enhancement", "P1", "P2", "area: api", "wontfix" };

	@Autowired
	SuggestRolesService service;
	@Autowired
	WorkspaceRepoRepository repos;
	@Autowired
	RepositoryLabelRepository labels;
	@Autowired
	AuditEntryRepository audit;
	@Autowired
	GitHubClients clients;
	@Autowired
	AgentRunServiceTest.SwitchableLlm llm;
	@Autowired
	JdbcTemplate jdbc;

	private final GitHubReader reader = mock(GitHubReader.class);
	private final UUID workspaceId = UUID.randomUUID();
	private final List<Label> onGitHub = new ArrayList<>();
	private WorkspaceRef workspace;
	private CurrentUser ada;
	private WorkspaceRepo repo;

	@BeforeEach
	void aConfirmedRepositoryWhoseLabelsHaveNoRoleYet() {
		UUID owner = TenantFixtures.workspace(jdbc, workspaceId);
		ada = new CurrentUser(owner, 5001, "ada");
		long installation = jdbc.queryForObject("""
				select i.github_installation_id from workspace w
				join github_installation i on i.id = w.installation_id where w.id = ?""", Long.class, workspaceId);
		workspace = new WorkspaceRef(workspaceId, installation, Set.of(REPO), null);

		repo = repos.save(WorkspaceRepo.connect(workspaceId, REPO, NOW));
		for (int i = 0; i < NAMES.length; i++) {
			Label label = new Label(i + 1, NAMES[i], "ededed", "About " + NAMES[i]);
			onGitHub.add(label);
			labels.save(RepositoryLabel.seen(repo.getId(), label, NOW));
		}
		repo.confirmLabels(NOW);
		repos.save(repo);

		reset(clients);
		when(clients.readerFor(anyLong())).thenReturn(reader);
		when(reader.listLabels(REPO)).thenAnswer(call -> List.copyOf(onGitHub));
		when(reader.listIssues(any(), any(), any())).thenReturn(List.of(
				TriageTestSupport.issue(1, "A", "", List.of("bug"), List.of(), 0),
				TriageTestSupport.issue(2, "B", "", List.of("bug", "area: api"), List.of(), 0),
				TriageTestSupport.issue(3, "C", "", List.of("enhancement"), List.of(), 0)));
		llm.delegate = ScriptedLlmClient.of(answer(goodEntries()));
	}

	@AfterEach
	void cleanTables() {
		jdbc.execute("delete from agent_step");
		jdbc.execute("delete from agent_run");
		TenantFixtures.clean(jdbc);
	}

	private static String entry(String name, String role, String definition, Integer rank) {
		return """
				{"name": "%s", "role": "%s", "definition": %s, "priority_rank": %s, "reason": "Because."}"""
				.formatted(name, role, definition == null ? "null" : "\"" + definition + "\"", rank);
	}

	private static List<String> goodEntries() {
		return List.of(entry("bug", "CATEGORY", "Something does not work.", null),
				entry("enhancement", "CATEGORY", "A request for new behaviour.", null),
				entry("P1", "PRIORITY", "Production is affected.", 1), entry("P2", "PRIORITY", "Important.", 2),
				entry("area: api", "TOPIC", null, null), entry("wontfix", "IGNORE", null, null));
	}

	private static LlmResponse answer(List<String> entries) {
		return LlmResponse.ofToolCall("a", "submit_label_roles",
				JSON.readTree("{\"labels\": [" + String.join(",", entries) + "]}"), new Usage(500, 200, 0));
	}

	private RepositoryLabel stored(String name) {
		return labels.findByWorkspaceRepositoryId(repo.getId()).stream()
				.filter(label -> label.getName().equals(name)).findFirst().orElseThrow();
	}

	private int runCount() {
		return jdbc.queryForObject("select count(*) from agent_run", Integer.class);
	}

	@Test
	void everyLabelGetsASuggestedRoleAndTheRepositoryIsNoLongerConfirmed() {
		SuggestRolesService.Result result = service.suggest(workspace, ada, repo.getId());

		assertThat(result.applied()).isEqualTo(6);
		assertThat(result.skipped()).isZero();
		assertThat(result.labels().confirmed()).isFalse();
		assertThat(repos.findByWorkspaceId(workspaceId).get(0).getLabelsConfirmedAt()).isNull();
		RepositoryLabel bug = stored("bug");
		assertThat(bug.getRole()).isEqualTo(LabelRole.CATEGORY);
		assertThat(bug.getRoleSource()).isEqualTo(RoleSource.LLM);
		assertThat(bug.getDefinition()).isEqualTo("Something does not work.");
		assertThat(stored("P2").getPriorityRank()).isEqualTo(2);
		assertThat(stored("wontfix").getRole()).isEqualTo(LabelRole.IGNORE);
	}

	@Test
	void theCallIsRecordedAsARunWithItsCostAndInTheAuditLog() {
		SuggestRolesService.Result result = service.suggest(workspace, ada, repo.getId());

		Map<String, Object> run = jdbc.queryForMap("select agent, status, input_tokens, output_tokens, triggered_by "
				+ "from agent_run where id = ?", result.runId());
		assertThat(run).containsEntry("agent", "label-role-suggester").containsEntry("status", "COMPLETED")
				.containsEntry("input_tokens", 500).containsEntry("output_tokens", 200)
				.containsEntry("triggered_by", ada.appUserId());
		List<AuditEntry> events = audit.findByWorkspaceIdOrderByIdAsc(workspaceId);
		assertThat(events).extracting(AuditEntry::getType).as("the run, then what came of it")
				.containsExactly("RUN_STARTED", "RUN_COMPLETED", "LABEL_ROLES_SUGGESTED");
		AuditEntry entry = events.get(2);
		assertThat(entry.getActor()).isEqualTo("ada");
		assertThat(entry.getRunId()).isEqualTo(result.runId());
		assertThat(entry.getPayload()).containsEntry("applied", 6);
	}

	@Test
	void theModelIsShownHowOftenEachLabelWasUsedAndLabelsNewOnGitHubAreIncluded() {
		onGitHub.add(new Label(7, "security", "ff0000", "Security issues"));
		List<String> entries = new ArrayList<>(goodEntries());
		entries.add(entry("security", "TOPIC", null, null));
		ScriptedLlmClient scripted = ScriptedLlmClient.of(answer(entries));
		llm.delegate = scripted;

		SuggestRolesService.Result result = service.suggest(workspace, ada, repo.getId());

		String message = ((ContentPart.Text) scripted.lastRequest().messages().get(0).parts().get(0)).text();
		assertThat(message).contains("7 labels of cvut-team/pm", "latest 3 issues")
				.contains("\"name\":\"bug\",\"description\":\"About bug\",\"used_by_recent_issues\":2")
				.contains("\"name\":\"security\"");
		assertThat(result.applied()).isEqualTo(7);
		assertThat(stored("security").getRole()).isEqualTo(LabelRole.TOPIC);
	}

	@Test
	void aRoleThatAPersonGaveIsKept() {
		RepositoryLabel bug = stored("bug");
		bug.assign(LabelRole.TOPIC, RoleSource.USER, null, null);
		labels.save(bug);

		SuggestRolesService.Result result = service.suggest(workspace, ada, repo.getId());

		assertThat(result.applied()).isEqualTo(5);
		assertThat(result.skipped()).isEqualTo(1);
		assertThat(stored("bug").getRole()).isEqualTo(LabelRole.TOPIC);
		assertThat(stored("bug").getRoleSource()).isEqualTo(RoleSource.USER);
	}

	@Test
	void aWorkspaceOverItsLimitGetsNoCallToTheModelAndNoChange() {
		for (int i = 0; i < 2; i++) {
			jdbc.update("""
					insert into agent_run (id, workspace_id, agent, trigger_source, status, started_at, model)
					values (?, ?, 'triage', 'MANUAL', 'RUNNING', ?, 'm')""", UUID.randomUUID(), workspaceId,
					Timestamp.from(NOW.minusSeconds(60)));
		}
		ScriptedLlmClient scripted = ScriptedLlmClient.of();
		llm.delegate = scripted;

		assertThatThrownBy(() -> service.suggest(workspace, ada, repo.getId()))
				.isInstanceOfSatisfying(ApiException.class,
						e -> assertThat(e.getBody().getProperties()).containsEntry("reason", "TOO_MANY_RUNS"))
				.hasFieldOrPropertyWithValue("statusCode", HttpStatus.TOO_MANY_REQUESTS);

		assertThat(scripted.callCount()).isZero();
		assertThat(runCount()).isEqualTo(2);
		assertThat(stored("bug").getRole()).isNull();
	}

	@Test
	void whenTheModelGivesNoUsableAnswerNothingIsChangedAndTheFailedRunIsKept() {
		llm.delegate = ScriptedLlmClient.of(answer(goodEntries().subList(0, 3)), answer(goodEntries().subList(0, 4)));

		assertThatThrownBy(() -> service.suggest(workspace, ada, repo.getId()))
				.isInstanceOfSatisfying(ApiException.class, e -> {
					assertThat(e.getStatusCode()).as("the model is the upstream").isEqualTo(HttpStatus.BAD_GATEWAY);
					assertThat(e.getBody().getProperties()).containsEntry("reason", FailureReason.INVALID_FINAL_ANSWER.name());
					assertThat(jdbc.queryForObject("select status from agent_run where id = ?", String.class,
							UUID.fromString((String) e.getBody().getProperties().get("runId")))).isEqualTo("FAILED");
				});

		assertThat(stored("bug").getRole()).isNull();
		assertThat(repos.findByWorkspaceId(workspaceId).get(0).getLabelsConfirmedAt()).as("still confirmed").isNotNull();
		assertThat(audit.findByWorkspaceIdOrderByIdAsc(workspaceId)).extracting(AuditEntry::getType)
				.as("the failed run is on record, but no roles were suggested")
				.doesNotContain("LABEL_ROLES_SUGGESTED").endsWith("RUN_FAILED");
	}

	@Test
	void aRepositoryWithoutLabelsHasNothingToSuggest() {
		onGitHub.clear();

		assertThatThrownBy(() -> service.suggest(workspace, ada, repo.getId())).isInstanceOf(ApiException.class)
				.hasFieldOrPropertyWithValue("statusCode", HttpStatus.CONFLICT).hasMessageContaining("no labels");

		assertThat(runCount()).isZero();
	}

	@Test
	void aRepositoryOfAnotherWorkspaceIsNotFound() {
		WorkspaceRef other = new WorkspaceRef(UUID.randomUUID(), 11, Set.of(), null);

		assertThatThrownBy(() -> service.suggest(other, ada, repo.getId())).isInstanceOf(ApiException.class)
				.hasFieldOrPropertyWithValue("statusCode", HttpStatus.NOT_FOUND);

		assertThat(runCount()).isZero();
	}
}
