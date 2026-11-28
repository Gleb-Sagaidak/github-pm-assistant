package cz.cvut.pmassistant.proposal.persistence;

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
import cz.cvut.pmassistant.proposal.ActionType;
import cz.cvut.pmassistant.proposal.ProposalStatus;
import cz.cvut.pmassistant.tenant.persistence.TenantFixtures;

import jakarta.persistence.EntityManager;
import tools.jackson.databind.JsonNode;
import tools.jackson.databind.json.JsonMapper;

/**
 * Proposals in a real Postgres: a status changes once, and the unique constraints stop a second proposal for a
 * run, a second decision and a second result.
 */
@DataJpaTest
@AutoConfigureTestDatabase(replace = AutoConfigureTestDatabase.Replace.NONE)
@Import(PostgresTestConfig.class)
class ProposalPersistenceTest {

	private static final JsonNode JSON = JsonMapper.shared().createObjectNode().put("value", "bug");
	private static final Instant LATER = PostgresTestConfig.NOW.plusSeconds(60);

	@Autowired
	ProposalRepository proposals;
	@Autowired
	ProposedActionRepository actions;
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

	private Proposal newProposal(UUID runId) {
		return proposals.save(Proposal.pending(workspace, 4242L, runId, "triage", 12, JSON, "abc123", null, null,
				PostgresTestConfig.NOW));
	}

	@Test
	void aDecisionMovesTheProposalOnlyOnce() {
		Proposal proposal = newProposal(newRun());

		int first = proposals.decide(proposal.getId(), workspace, ProposalStatus.PENDING, ProposalStatus.APPROVED,
				LATER);
		int second = proposals.decide(proposal.getId(), workspace, ProposalStatus.PENDING, ProposalStatus.REJECTED,
				LATER);

		assertThat(first).isEqualTo(1);
		assertThat(second).isZero();
		Proposal stored = proposals.findByIdAndWorkspaceId(proposal.getId(), workspace).orElseThrow();
		assertThat(stored.getStatus()).isEqualTo(ProposalStatus.APPROVED);
		assertThat(stored.getDecidedAt()).isEqualTo(LATER);
	}

	@Test
	void aProposalOfAnotherWorkspaceIsNeitherFoundNorChanged() {
		Proposal proposal = newProposal(newRun());
		UUID other = UUID.randomUUID();
		TenantFixtures.workspace(jdbc, other);

		assertThat(proposals.findByIdAndWorkspaceId(proposal.getId(), other)).isEmpty();
		assertThat(proposals.decide(proposal.getId(), other, ProposalStatus.PENDING, ProposalStatus.APPROVED, LATER))
				.isZero();
	}

	@Test
	void finishingKeepsTheTimeOfTheApplication() {
		Proposal proposal = newProposal(newRun());
		proposals.decide(proposal.getId(), workspace, ProposalStatus.PENDING, ProposalStatus.APPROVED, LATER);

		int changed = proposals.finish(proposal.getId(), workspace, ProposalStatus.APPROVED, ProposalStatus.APPLIED,
				LATER.plusSeconds(5));

		assertThat(changed).isEqualTo(1);
		Proposal stored = proposals.findByIdAndWorkspaceId(proposal.getId(), workspace).orElseThrow();
		assertThat(stored.getStatus()).isEqualTo(ProposalStatus.APPLIED);
		assertThat(stored.getAppliedAt()).isEqualTo(LATER.plusSeconds(5));
	}

	@Test
	void aRunHasAtMostOneProposal() {
		UUID run = newRun();
		newProposal(run);
		newProposal(run);

		assertThatThrownBy(entityManager::flush).isInstanceOf(ConstraintViolationException.class)
				.hasMessageContaining("proposal_run_id_key");
	}

	@Test
	void aProposalHasAtMostOneDecision() {
		Proposal proposal = newProposal(newRun());
		decisions.save(Decision.of(proposal.getId(), Decision.Outcome.APPROVED, "ada", LATER, null));
		decisions.save(Decision.of(proposal.getId(), Decision.Outcome.REJECTED, "bob", LATER, "too late"));

		assertThatThrownBy(entityManager::flush).isInstanceOf(ConstraintViolationException.class);
	}

	@Test
	void anActionHasAtMostOneResult() {
		Proposal proposal = newProposal(newRun());
		ProposedAction action = actions
				.save(ProposedAction.of(proposal.getId(), 1, ActionType.ADD_LABEL, 12, JSON, "it is a bug"));
		results.save(ActionResult.of(action.getId(), ActionResult.Status.APPLIED, null, "req-1", LATER));
		results.save(ActionResult.of(action.getId(), ActionResult.Status.APPLIED, null, "req-2", LATER));

		assertThatThrownBy(entityManager::flush).isInstanceOf(ConstraintViolationException.class);
	}

	@Test
	void actionsComeBackInTheOrderTheyAreApplied() {
		Proposal proposal = newProposal(newRun());
		actions.save(ProposedAction.of(proposal.getId(), 2, ActionType.REMOVE_LABEL, 12, JSON, "second"));
		actions.save(ProposedAction.of(proposal.getId(), 1, ActionType.ADD_LABEL, 12, JSON, "first"));

		assertThat(actions.findByProposalIdOrderBySeqAsc(proposal.getId())).extracting(ProposedAction::getJustification)
				.containsExactly("first", "second");
	}
}
