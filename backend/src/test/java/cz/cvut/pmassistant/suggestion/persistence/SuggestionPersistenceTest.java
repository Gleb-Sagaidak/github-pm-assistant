package cz.cvut.pmassistant.suggestion.persistence;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;

import java.time.Instant;
import java.util.UUID;

import org.hibernate.exception.ConstraintViolationException;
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
import cz.cvut.pmassistant.suggestion.ActionType;
import cz.cvut.pmassistant.suggestion.SuggestionStatus;
import cz.cvut.pmassistant.tenant.persistence.TenantFixtures;

import jakarta.persistence.EntityManager;
import tools.jackson.databind.JsonNode;
import tools.jackson.databind.json.JsonMapper;

/**
 * Suggestions in a real Postgres: a status changes once, and the unique constraints stop a second suggestion for a
 * run, a second decision and a second result.
 */
@DataJpaTest
@AutoConfigureTestDatabase(replace = AutoConfigureTestDatabase.Replace.NONE)
@Import(PostgresTestConfig.class)
class SuggestionPersistenceTest {

	private static final JsonNode JSON = JsonMapper.shared().createObjectNode().put("value", "bug");
	private static final Instant LATER = PostgresTestConfig.NOW.plusSeconds(60);

	@Autowired
	SuggestionRepository suggestions;
	@Autowired
	SuggestedActionRepository actions;
	@Autowired
	DecisionRepository decisions;
	@Autowired
	ActionResultRepository results;
	@Autowired
	AgentRunRepository runs;
	@Autowired
	EntityManager entityManager;
	@Autowired
	JdbcTemplate jdbc;

	private final UUID workspace = UUID.randomUUID();

	@BeforeEach
	void createWorkspace() {
		TenantFixtures.workspace(jdbc, workspace);
	}

	private UUID newRun() {
		UUID runId = UUID.randomUUID();
		runs.save(AgentRun.started(new RunStart(runId, workspace, 4242L, null, "triage", "MANUAL", null, "model",
				PostgresTestConfig.NOW)));
		return runId;
	}

	private Suggestion newSuggestion(UUID runId) {
		return suggestions.save(Suggestion.pending(workspace, 4242L, runId, "triage", 12, JSON, "abc123", null, null,
				PostgresTestConfig.NOW));
	}

	@Test
	void aDecisionMovesTheSuggestionOnlyOnce() {
		Suggestion suggestion = newSuggestion(newRun());

		int first = suggestions.decide(suggestion.getId(), workspace, SuggestionStatus.PENDING, SuggestionStatus.APPROVED,
				LATER);
		int second = suggestions.decide(suggestion.getId(), workspace, SuggestionStatus.PENDING, SuggestionStatus.REJECTED,
				LATER);

		assertThat(first).isEqualTo(1);
		assertThat(second).isZero();
		Suggestion stored = suggestions.findByIdAndWorkspaceId(suggestion.getId(), workspace).orElseThrow();
		assertThat(stored.getStatus()).isEqualTo(SuggestionStatus.APPROVED);
		assertThat(stored.getDecidedAt()).isEqualTo(LATER);
	}

	@Test
	void aSuggestionOfAnotherWorkspaceIsNeitherFoundNorChanged() {
		Suggestion suggestion = newSuggestion(newRun());
		UUID other = UUID.randomUUID();
		TenantFixtures.workspace(jdbc, other);

		assertThat(suggestions.findByIdAndWorkspaceId(suggestion.getId(), other)).isEmpty();
		assertThat(suggestions.decide(suggestion.getId(), other, SuggestionStatus.PENDING, SuggestionStatus.APPROVED, LATER))
				.isZero();
	}

	@Test
	void finishingKeepsTheTimeOfTheApplication() {
		Suggestion suggestion = newSuggestion(newRun());
		suggestions.decide(suggestion.getId(), workspace, SuggestionStatus.PENDING, SuggestionStatus.APPROVED, LATER);

		int changed = suggestions.finish(suggestion.getId(), workspace, SuggestionStatus.APPROVED, SuggestionStatus.APPLIED,
				LATER.plusSeconds(5));

		assertThat(changed).isEqualTo(1);
		Suggestion stored = suggestions.findByIdAndWorkspaceId(suggestion.getId(), workspace).orElseThrow();
		assertThat(stored.getStatus()).isEqualTo(SuggestionStatus.APPLIED);
		assertThat(stored.getAppliedAt()).isEqualTo(LATER.plusSeconds(5));
	}

	@Test
	void aRunHasAtMostOneSuggestion() {
		UUID run = newRun();
		newSuggestion(run);
		newSuggestion(run);

		assertThatThrownBy(entityManager::flush).isInstanceOf(ConstraintViolationException.class)
				.hasMessageContaining("suggestion_run_id_key");
	}

	@Test
	void aSuggestionHasAtMostOneDecision() {
		Suggestion suggestion = newSuggestion(newRun());
		decisions.save(Decision.of(suggestion.getId(), Decision.Outcome.APPROVED, "ada", LATER, null));
		decisions.save(Decision.of(suggestion.getId(), Decision.Outcome.REJECTED, "bob", LATER, "too late"));

		assertThatThrownBy(entityManager::flush).isInstanceOf(ConstraintViolationException.class);
	}

	@Test
	void anActionHasAtMostOneResult() {
		Suggestion suggestion = newSuggestion(newRun());
		SuggestedAction action = actions
				.save(SuggestedAction.of(suggestion.getId(), 1, ActionType.ADD_LABEL, 12, JSON, "it is a bug"));
		results.save(ActionResult.of(action.getId(), ActionResult.Status.APPLIED, null, "req-1", LATER));
		results.save(ActionResult.of(action.getId(), ActionResult.Status.APPLIED, null, "req-2", LATER));

		assertThatThrownBy(entityManager::flush).isInstanceOf(ConstraintViolationException.class);
	}

	@Test
	void actionsComeBackInTheOrderTheyAreApplied() {
		Suggestion suggestion = newSuggestion(newRun());
		actions.save(SuggestedAction.of(suggestion.getId(), 2, ActionType.REMOVE_LABEL, 12, JSON, "second"));
		actions.save(SuggestedAction.of(suggestion.getId(), 1, ActionType.ADD_LABEL, 12, JSON, "first"));

		assertThat(actions.findBySuggestionIdOrderBySeqAsc(suggestion.getId())).extracting(SuggestedAction::getJustification)
				.containsExactly("first", "second");
	}
}
