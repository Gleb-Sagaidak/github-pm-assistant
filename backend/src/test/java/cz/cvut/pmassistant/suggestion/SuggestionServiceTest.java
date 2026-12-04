package cz.cvut.pmassistant.suggestion;

import static cz.cvut.pmassistant.agent.triage.TriageTestSupport.issue;
import static cz.cvut.pmassistant.agent.triage.TriageTestSupport.wordLabels;
import static org.assertj.core.api.Assertions.assertThat;

import java.util.List;
import java.util.Optional;
import java.util.UUID;

import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.data.jpa.test.autoconfigure.DataJpaTest;
import org.springframework.boot.jdbc.test.autoconfigure.AutoConfigureTestDatabase;
import org.springframework.context.annotation.Import;
import org.springframework.jdbc.core.JdbcTemplate;

import cz.cvut.pmassistant.agent.AgentRunRecorder.RunStart;
import cz.cvut.pmassistant.agent.persistence.AgentRun;
import cz.cvut.pmassistant.agent.persistence.AgentRunRepository;
import cz.cvut.pmassistant.agent.persistence.PostgresTestConfig;
import cz.cvut.pmassistant.agent.triage.IssueSnapshot;
import cz.cvut.pmassistant.agent.triage.TriageResult;
import cz.cvut.pmassistant.agent.triage.TriageResult.Choice;
import cz.cvut.pmassistant.audit.persistence.AuditEntry;
import cz.cvut.pmassistant.audit.persistence.AuditEntryRepository;
import cz.cvut.pmassistant.audit.persistence.JpaAuditLog;
import cz.cvut.pmassistant.suggestion.persistence.SuggestionRepository;
import cz.cvut.pmassistant.suggestion.persistence.SuggestedAction;
import cz.cvut.pmassistant.suggestion.persistence.SuggestedActionRepository;
import cz.cvut.pmassistant.tenant.persistence.TenantFixtures;

/**
 * Making suggestions from run answers, in a real Postgres: a suggestion with its actions and its audit event, no
 * suggestion when there is nothing to change, and no second suggestion for the same run.
 */
@DataJpaTest
@AutoConfigureTestDatabase(replace = AutoConfigureTestDatabase.Replace.NONE)
@Import({ PostgresTestConfig.class, SuggestionService.class, JpaAuditLog.class })
class SuggestionServiceTest {

	@Autowired
	SuggestionService service;
	@Autowired
	SuggestionRepository suggestions;
	@Autowired
	SuggestedActionRepository actions;
	@Autowired
	AuditEntryRepository audit;
	@Autowired
	AgentRunRepository runs;
	@Autowired
	JdbcTemplate jdbc;

	private final UUID workspace = UUID.randomUUID();
	private UUID run;

	@BeforeEach
	void aWorkspaceWithARunThatCompleted() {
		TenantFixtures.workspace(jdbc, workspace);
		run = UUID.randomUUID();
		runs.save(AgentRun.started(new RunStart(run, workspace, 4242L, null, "triage", "MANUAL", null, "model",
				PostgresTestConfig.NOW)));
	}

	private static IssueSnapshot snapshot(String... labels) {
		return IssueSnapshot.from(issue(12, "Crash", "Body", List.of(labels), List.of(), 0));
	}

	private static TriageResult result(String category) {
		return new TriageResult(12, new Choice(category, "It crashes"), List.of(), null, null, List.of());
	}

	private Optional<UUID> suggest(IssueSnapshot snapshot, TriageResult result) {
		return service.suggest(workspace, "triage", 4242L, 12, run, snapshot, wordLabels(), result);
	}

	@Test
	void anAnswerThatChangesTheIssueBecomesAPendingSuggestionWithItsActionsAndAnEvent() {
		UUID id = suggest(snapshot("feature"), result("bug")).orElseThrow();

		var suggestion = suggestions.findByIdAndWorkspaceId(id, workspace).orElseThrow();
		assertThat(suggestion.getStatus()).isEqualTo(SuggestionStatus.PENDING);
		assertThat(suggestion.getRunId()).isEqualTo(run);
		assertThat(suggestion.getSnapshotHash()).isEqualTo(snapshot("feature").hash());
		assertThat(actions.findBySuggestionIdOrderBySeqAsc(id)).extracting(SuggestedAction::getType)
				.containsExactly(ActionType.ADD_LABEL, ActionType.REMOVE_LABEL);

		List<AuditEntry> events = audit.findByWorkspaceIdOrderByIdAsc(workspace);
		assertThat(events).extracting(AuditEntry::getType).containsExactly("SUGGESTION_CREATED");
		assertThat(events.get(0).getSuggestionId()).isEqualTo(id);
		assertThat(events.get(0).getRunId()).isEqualTo(run);
		assertThat(events.get(0).getIssueNumber()).isEqualTo(12);
		assertThat((List<?>) events.get(0).getPayload().get("actions")).hasSize(2);
	}

	@Test
	void anAnswerThatChangesNothingMakesNoSuggestionAndSaysSoInTheAuditLog() {
		Optional<UUID> id = suggest(snapshot("bug"), result("bug"));

		assertThat(id).isEmpty();
		assertThat(jdbc.queryForObject("select count(*) from suggestion", Integer.class)).isZero();
		assertThat(audit.findByWorkspaceIdOrderByIdAsc(workspace)).extracting(AuditEntry::getType)
				.containsExactly("NO_ACTIONS_NEEDED");
	}

	@Test
	void askingAgainForTheSameRunGivesTheSuggestionThatExists() {
		UUID first = suggest(snapshot("feature"), result("bug")).orElseThrow();
		UUID second = suggest(snapshot("feature"), result("bug")).orElseThrow();

		assertThat(second).isEqualTo(first);
		assertThat(jdbc.queryForObject("select count(*) from suggestion", Integer.class)).isEqualTo(1);
		assertThat(audit.findByWorkspaceIdOrderByIdAsc(workspace)).hasSize(1);
	}
}
