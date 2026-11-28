package cz.cvut.pmassistant.agent.persistence;

import static org.assertj.core.api.Assertions.assertThat;

import java.time.Clock;
import java.time.ZoneOffset;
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
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.transaction.annotation.Propagation;
import org.springframework.transaction.annotation.Transactional;

import cz.cvut.pmassistant.agent.AgentDefinition;
import cz.cvut.pmassistant.agent.AgentLoop;
import cz.cvut.pmassistant.agent.AgentRunRecorder.RunStart;
import cz.cvut.pmassistant.agent.AgentRunRequest;
import cz.cvut.pmassistant.agent.FinalAnswerCheck;
import cz.cvut.pmassistant.agent.RunContext;
import cz.cvut.pmassistant.agent.RunLimits;
import cz.cvut.pmassistant.agent.Tool;
import cz.cvut.pmassistant.agent.ToolOutcome;
import cz.cvut.pmassistant.audit.persistence.AuditEntry;
import cz.cvut.pmassistant.audit.persistence.AuditEntryRepository;
import cz.cvut.pmassistant.audit.persistence.JpaAuditLog;
import cz.cvut.pmassistant.github.RunScopedCache;
import cz.cvut.pmassistant.llm.LlmUnavailableException;
import cz.cvut.pmassistant.llm.fake.ScriptedLlmClient;
import cz.cvut.pmassistant.llm.model.LlmResponse;
import cz.cvut.pmassistant.llm.model.ToolSpec;
import cz.cvut.pmassistant.llm.model.Usage;
import cz.cvut.pmassistant.tenant.WorkspaceRef;
import cz.cvut.pmassistant.tenant.persistence.TenantFixtures;

import tools.jackson.databind.JsonNode;
import tools.jackson.databind.json.JsonMapper;

/**
 * What a run leaves in the audit log (FR10): its start, every tool call, a rejected answer, an unreachable model
 * and its end, in the order they happened. The recorder commits on its own, so the test runs without a
 * transaction and cleans up afterwards.
 */
@DataJpaTest
@AutoConfigureTestDatabase(replace = AutoConfigureTestDatabase.Replace.NONE)
@Import({ PostgresTestConfig.class, JpaAgentRunRecorder.class, JpaAuditLog.class })
@Transactional(propagation = Propagation.NOT_SUPPORTED)
class RunAuditEventsTest {

	private static final JsonMapper JSON = JsonMapper.shared();
	private static final UUID WORKSPACE = UUID.fromString("00000000-0000-0000-0000-0000000000a1");

	@Autowired
	JpaAgentRunRecorder recorder;
	@Autowired
	AgentRunRepository runs;
	@Autowired
	AuditEntryRepository audit;
	@Autowired
	JdbcTemplate jdbc;

	@BeforeEach
	void createWorkspace() {
		TenantFixtures.workspace(jdbc, WORKSPACE);
	}

	@AfterEach
	void cleanTables() {
		jdbc.execute("delete from agent_step");
		jdbc.execute("delete from agent_run");
		TenantFixtures.clean(jdbc);
	}

	private static JsonNode json(String text) {
		return JSON.readTree(text);
	}

	private static RunContext context() {
		return new RunContext(UUID.randomUUID(), new WorkspaceRef(WORKSPACE, 11, Set.of(), null), new RunScopedCache(),
				Clock.fixed(PostgresTestConfig.NOW, ZoneOffset.UTC));
	}

	private static Tool getIssue() {
		return new Tool() {
			@Override
			public ToolSpec spec() {
				return new ToolSpec("get_issue", "Reads an issue", json("{\"type\":\"object\"}"), false);
			}

			@Override
			public ToolOutcome execute(JsonNode arguments, RunContext context) {
				return ToolOutcome.ok("Issue 7: " + "x".repeat(2000));
			}
		};
	}

	private AgentDefinition agent(FinalAnswerCheck check) {
		return new AgentDefinition("triage", "You triage issues.", List.of(getIssue()),
				new ToolSpec("submit_result", "Final answer", json("{\"type\":\"object\"}"), true), RunLimits.standard(),
				check);
	}

	private List<AuditEntry> events() {
		return audit.findByWorkspaceIdOrderByIdAsc(WORKSPACE);
	}

	@Test
	void aCompletedRunLeavesItsStartItsToolCallsAndItsEnd() {
		RunContext context = context();
		ScriptedLlmClient llm = ScriptedLlmClient.of(
				LlmResponse.ofToolCall("c1", "get_issue", json("{\"number\":7,\"nested\":{\"tags\":[\"a\"]}}"),
						new Usage(100, 20, 0)),
				LlmResponse.ofToolCall("c2", "submit_result", json("{\"category\":\"bug\"}"), new Usage(150, 30, 0)));
		runs.save(AgentRun.queued(new RunStart(context.runId(), WORKSPACE,
				4242L, null, "triage", "MANUAL", json("{\"issueNumber\":7}"), "scripted", PostgresTestConfig.NOW), 7));

		new AgentLoop(llm, recorder).run(new AgentRunRequest(agent(FinalAnswerCheck.none()), "go", "MANUAL", null,
				4242L, json("{\"issueNumber\":7}")), context);

		List<AuditEntry> events = events();
		assertThat(events).extracting(AuditEntry::getType).containsExactly("RUN_STARTED", "TOOL_CALLED", "RUN_COMPLETED");
		assertThat(events).allSatisfy(event -> {
			assertThat(event.getActor()).isEqualTo("triage");
			assertThat(event.getRunId()).isEqualTo(context.runId());
			assertThat(event.getIssueNumber()).isEqualTo(7);
		});
		Map<String, Object> call = events.get(1).getPayload();
		assertThat(call).containsEntry("tool", "get_issue").containsEntry("isError", false);
		assertThat(call.get("arguments")).isEqualTo(Map.of("number", 7, "nested", Map.of("tags", List.of("a"))));
		assertThat((String) call.get("result")).as("long results are shortened").hasSize(503).endsWith("...");
		assertThat(events.get(2).getPayload()).containsEntry("steps", 2).containsEntry("inputTokens", 250);
	}

	@Test
	void anAnswerThatIsRejectedTwiceLeavesWhatWasWrongAndWhyTheRunFailed() {
		RunContext context = context();
		ScriptedLlmClient llm = ScriptedLlmClient.of(
				LlmResponse.ofToolCall("c1", "submit_result", json("{\"category\":\"nope\"}"), Usage.ZERO),
				LlmResponse.ofToolCall("c2", "submit_result", json("{\"category\":\"nope\"}"), Usage.ZERO));

		new AgentLoop(llm, recorder).run(AgentRunRequest.manual(
				agent((arguments, ctx) -> List.of("category 'nope' is not a label of this repository")), "go"), context);

		List<AuditEntry> events = events();
		assertThat(events).extracting(AuditEntry::getType).containsExactly("RUN_STARTED", "OUTPUT_INVALID",
				"TOOL_CALLED", "OUTPUT_INVALID", "TOOL_CALLED", "RUN_FAILED");
		assertThat(events.get(1).getPayload()).containsEntry("problems", "category 'nope' is not a label of this repository")
				.containsEntry("output", Map.of("category", "nope"));
		assertThat(events.get(5).getPayload()).containsEntry("reason", "INVALID_FINAL_ANSWER");
	}

	@Test
	void anUnreachableModelIsAnExternalApiErrorAndAFailedRun() {
		RunContext context = context();
		ScriptedLlmClient llm = ScriptedLlmClient.of(
				new LlmUnavailableException(LlmUnavailableException.Reason.OTHER, "connection refused", null));

		new AgentLoop(llm, recorder).run(AgentRunRequest.manual(agent(FinalAnswerCheck.none()), "go"), context);

		List<AuditEntry> events = events();
		assertThat(events).extracting(AuditEntry::getType).containsExactly("RUN_STARTED", "RUN_FAILED",
				"EXTERNAL_API_ERROR");
		assertThat(events.get(2).getPayload()).containsEntry("service", "llm");
		assertThat((String) events.get(2).getPayload().get("detail")).contains("connection refused");
	}
}
