package cz.cvut.pmassistant.proposal;

import static cz.cvut.pmassistant.agent.triage.TriageTestSupport.REPO;
import static cz.cvut.pmassistant.agent.triage.TriageTestSupport.issue;
import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.when;

import java.time.Instant;
import java.util.List;
import java.util.Set;
import java.util.UUID;

import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.data.jpa.test.autoconfigure.DataJpaTest;
import org.springframework.boot.jdbc.test.autoconfigure.AutoConfigureTestDatabase;
import org.springframework.context.annotation.Import;
import org.springframework.http.HttpStatus;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.test.context.bean.override.mockito.MockitoBean;

import cz.cvut.pmassistant.agent.AgentRunRecorder.RunStart;
import cz.cvut.pmassistant.agent.persistence.AgentRun;
import cz.cvut.pmassistant.agent.persistence.AgentRunRepository;
import cz.cvut.pmassistant.agent.persistence.PostgresTestConfig;
import cz.cvut.pmassistant.agent.triage.IssueSnapshot;
import cz.cvut.pmassistant.api.ApiException;
import cz.cvut.pmassistant.github.GitHubClients;
import cz.cvut.pmassistant.github.GitHubReader;
import cz.cvut.pmassistant.github.http.GitHubApiException;
import cz.cvut.pmassistant.proposal.persistence.ActionResult;
import cz.cvut.pmassistant.proposal.persistence.ActionResultRepository;
import cz.cvut.pmassistant.proposal.persistence.Decision;
import cz.cvut.pmassistant.proposal.persistence.DecisionRepository;
import cz.cvut.pmassistant.proposal.persistence.Proposal;
import cz.cvut.pmassistant.proposal.persistence.ProposalRepository;
import cz.cvut.pmassistant.proposal.persistence.ProposedAction;
import cz.cvut.pmassistant.proposal.persistence.ProposedActionRepository;
import cz.cvut.pmassistant.tenant.WorkspaceRef;
import cz.cvut.pmassistant.tenant.persistence.TenantFixtures;

import tools.jackson.databind.json.JsonMapper;

/** Listing and opening proposals in a real Postgres, with GitHub replaced by a mock. */
@DataJpaTest
@AutoConfigureTestDatabase(replace = AutoConfigureTestDatabase.Replace.NONE)
@Import({ PostgresTestConfig.class, ProposalQueries.class })
class ProposalQueriesTest {

	private static final JsonMapper JSON = JsonMapper.shared();

	@Autowired
	ProposalQueries queries;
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
	JdbcTemplate jdbc;
	@MockitoBean
	GitHubClients clients;

	private final GitHubReader reader = mock(GitHubReader.class);
	private final UUID workspaceId = UUID.randomUUID();
	private final WorkspaceRef workspace = new WorkspaceRef(workspaceId, 11, Set.of(REPO), null);
	private final IssueSnapshot seen = IssueSnapshot.from(issue(12, "Crash", "Body", List.of("feature"), List.of(), 0));

	@BeforeEach
	void aWorkspaceWhoseGitHubShowsTheIssueAsTheAgentSawIt() {
		TenantFixtures.workspace(jdbc, workspaceId);
		when(clients.readerFor(11)).thenReturn(reader);
		when(reader.getIssue(REPO, 12)).thenReturn(issue(12, "Crash", "Body", List.of("feature"), List.of(), 0));
	}

	private Proposal propose(UUID workspace, ProposalStatus status, Instant createdAt) {
		UUID run = UUID.randomUUID();
		runs.save(AgentRun.started(new RunStart(run, workspace, 4242L, null, "triage", "MANUAL", null, "model",
				createdAt)));
		Proposal proposal = proposals.save(Proposal.pending(workspace, 4242L, run, "triage", 12, JSON.valueToTree(seen),
				seen.hash(), JSON.createObjectNode(), null, createdAt));
		if (status != ProposalStatus.PENDING) {
			proposals.decide(proposal.getId(), workspace, ProposalStatus.PENDING, status, createdAt);
		}
		return proposal;
	}

	@Test
	void theListIsNewestFirstCanBeNarrowedByStatusAndShowsTheIssueTitle() {
		Instant now = PostgresTestConfig.NOW;
		Proposal oldest = propose(workspaceId, ProposalStatus.REJECTED, now.minusSeconds(120));
		Proposal middle = propose(workspaceId, ProposalStatus.PENDING, now.minusSeconds(60));
		Proposal newest = propose(workspaceId, ProposalStatus.PENDING, now);

		ProposalQueries.Page all = queries.list(workspace, null, 0);
		ProposalQueries.Page pending = queries.list(workspace, ProposalStatus.PENDING, 0);

		assertThat(all.proposals()).extracting(ProposalQueries.Summary::id).containsExactly(newest.getId(),
				middle.getId(), oldest.getId());
		assertThat(all.proposals().get(0).title()).isEqualTo("Crash");
		assertThat(pending.proposals()).extracting(ProposalQueries.Summary::id).containsExactly(newest.getId(),
				middle.getId());
		assertThat(all.hasMore()).isFalse();
	}

	@Test
	void aPageOfTwentyIsFollowedByTheRest() {
		for (int i = 0; i < ProposalQueries.PAGE_SIZE + 1; i++) {
			propose(workspaceId, ProposalStatus.PENDING, PostgresTestConfig.NOW.minusSeconds(i));
		}

		ProposalQueries.Page first = queries.list(workspace, null, 0);
		ProposalQueries.Page second = queries.list(workspace, null, 1);

		assertThat(first.proposals()).hasSize(ProposalQueries.PAGE_SIZE);
		assertThat(first.hasMore()).isTrue();
		assertThat(second.proposals()).hasSize(1);
		assertThat(second.hasMore()).isFalse();
	}

	@Test
	void aProposalIsShownWithItsActionsItsDecisionAndTheirResults() {
		Proposal proposal = propose(workspaceId, ProposalStatus.APPROVED, PostgresTestConfig.NOW);
		ProposedAction add = actions.save(ProposedAction.of(proposal.getId(), 1, ActionType.ADD_LABEL, 12,
				JSON.createObjectNode().put("value", "bug"), "It crashes"));
		actions.save(ProposedAction.of(proposal.getId(), 2, ActionType.REMOVE_LABEL, 12,
				JSON.createObjectNode().put("value", "feature"), "Replaced"));
		decisions.save(Decision.of(proposal.getId(), Decision.Outcome.APPROVED, "ada", PostgresTestConfig.NOW, "ok"));
		results.save(ActionResult.of(add.getId(), ActionResult.Status.APPLIED, null, "req-1", PostgresTestConfig.NOW));

		ProposalQueries.Detail detail = queries.get(workspace, proposal.getId());

		assertThat(detail.status()).isEqualTo("APPROVED");
		assertThat(detail.runId()).isEqualTo(proposal.getRunId());
		assertThat(detail.snapshot().get("title").asString()).isEqualTo("Crash");
		assertThat(detail.actions()).extracting(ProposalQueries.ActionView::type).containsExactly("ADD_LABEL",
				"REMOVE_LABEL");
		assertThat(detail.actions().get(0).result().githubRequestId()).isEqualTo("req-1");
		assertThat(detail.actions().get(1).result()).isNull();
		assertThat(detail.decision().decidedBy()).isEqualTo("ada");
		assertThat(detail.currentIssue().changedSince()).isFalse();
	}

	@Test
	void theIssueAsItIsNowIsShownAndMarkedWhenItChangedSinceTheAgentLookedAtIt() {
		Proposal proposal = propose(workspaceId, ProposalStatus.PENDING, PostgresTestConfig.NOW);
		when(reader.getIssue(REPO, 12)).thenReturn(issue(12, "Crash", "Body", List.of("feature", "bug"), List.of(), 0));

		ProposalQueries.CurrentIssue current = queries.get(workspace, proposal.getId()).currentIssue();

		assertThat(current.changedSince()).isTrue();
		assertThat(current.issue().labels()).containsExactly("bug", "feature");
	}

	@Test
	void whenGitHubCannotBeAskedTheProposalIsStillShown() {
		Proposal proposal = propose(workspaceId, ProposalStatus.PENDING, PostgresTestConfig.NOW);
		when(reader.getIssue(REPO, 12)).thenThrow(mock(GitHubApiException.class));

		assertThat(queries.get(workspace, proposal.getId()).currentIssue()).isNull();
	}

	@Test
	void aProposalOfAnotherWorkspaceIsNotFound() {
		UUID other = UUID.randomUUID();
		TenantFixtures.workspace(jdbc, other);
		Proposal foreign = propose(other, ProposalStatus.PENDING, PostgresTestConfig.NOW);

		assertThatThrownBy(() -> queries.get(workspace, foreign.getId())).isInstanceOfSatisfying(ApiException.class,
				e -> assertThat(e.getStatusCode()).isEqualTo(HttpStatus.NOT_FOUND));
		assertThat(queries.list(workspace, null, 0).proposals()).isEmpty();
	}
}
