package cz.cvut.pmassistant.suggestion;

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
import cz.cvut.pmassistant.suggestion.persistence.ActionResult;
import cz.cvut.pmassistant.suggestion.persistence.ActionResultRepository;
import cz.cvut.pmassistant.suggestion.persistence.Decision;
import cz.cvut.pmassistant.suggestion.persistence.DecisionRepository;
import cz.cvut.pmassistant.suggestion.persistence.Suggestion;
import cz.cvut.pmassistant.suggestion.persistence.SuggestionRepository;
import cz.cvut.pmassistant.suggestion.persistence.SuggestedAction;
import cz.cvut.pmassistant.suggestion.persistence.SuggestedActionRepository;
import cz.cvut.pmassistant.tenant.WorkspaceRef;
import cz.cvut.pmassistant.tenant.persistence.TenantFixtures;

import tools.jackson.databind.json.JsonMapper;

/** Listing and opening suggestions in a real Postgres, with GitHub replaced by a mock. */
@DataJpaTest
@AutoConfigureTestDatabase(replace = AutoConfigureTestDatabase.Replace.NONE)
@Import({ PostgresTestConfig.class, SuggestionQueries.class })
class SuggestionQueriesTest {

	private static final JsonMapper JSON = JsonMapper.shared();

	@Autowired
	SuggestionQueries queries;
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

	private Suggestion suggest(UUID workspace, SuggestionStatus status, Instant createdAt) {
		UUID run = UUID.randomUUID();
		runs.save(AgentRun.started(new RunStart(run, workspace, 4242L, null, "triage", "MANUAL", null, "model",
				createdAt)));
		Suggestion suggestion = suggestions.save(Suggestion.pending(workspace, 4242L, run, "triage", 12, JSON.valueToTree(seen),
				seen.hash(), JSON.createObjectNode(), null, createdAt));
		if (status != SuggestionStatus.PENDING) {
			suggestions.decide(suggestion.getId(), workspace, SuggestionStatus.PENDING, status, createdAt);
		}
		return suggestion;
	}

	@Test
	void theListIsNewestFirstCanBeNarrowedByStatusAndShowsTheIssueTitle() {
		Instant now = PostgresTestConfig.NOW;
		Suggestion oldest = suggest(workspaceId, SuggestionStatus.REJECTED, now.minusSeconds(120));
		Suggestion middle = suggest(workspaceId, SuggestionStatus.PENDING, now.minusSeconds(60));
		Suggestion newest = suggest(workspaceId, SuggestionStatus.PENDING, now);

		SuggestionQueries.Page all = queries.list(workspace, null, 0);
		SuggestionQueries.Page pending = queries.list(workspace, SuggestionStatus.PENDING, 0);

		assertThat(all.suggestions()).extracting(SuggestionQueries.Summary::id).containsExactly(newest.getId(),
				middle.getId(), oldest.getId());
		assertThat(all.suggestions().get(0).title()).isEqualTo("Crash");
		assertThat(pending.suggestions()).extracting(SuggestionQueries.Summary::id).containsExactly(newest.getId(),
				middle.getId());
		assertThat(all.hasMore()).isFalse();
	}

	@Test
	void aPageOfTwentyIsFollowedByTheRest() {
		for (int i = 0; i < SuggestionQueries.PAGE_SIZE + 1; i++) {
			suggest(workspaceId, SuggestionStatus.PENDING, PostgresTestConfig.NOW.minusSeconds(i));
		}

		SuggestionQueries.Page first = queries.list(workspace, null, 0);
		SuggestionQueries.Page second = queries.list(workspace, null, 1);

		assertThat(first.suggestions()).hasSize(SuggestionQueries.PAGE_SIZE);
		assertThat(first.hasMore()).isTrue();
		assertThat(second.suggestions()).hasSize(1);
		assertThat(second.hasMore()).isFalse();
	}

	@Test
	void theListShowsWhatEachSuggestionWouldChangeInTheOrderOfApplication() {
		Suggestion first = suggest(workspaceId, SuggestionStatus.PENDING, PostgresTestConfig.NOW);
		Suggestion second = suggest(workspaceId, SuggestionStatus.PENDING, PostgresTestConfig.NOW.minusSeconds(5));
		actions.save(SuggestedAction.of(first.getId(), 1, ActionType.ADD_LABEL, 12,
				JSON.createObjectNode().put("value", "bug"), "It crashes"));
		actions.save(SuggestedAction.of(first.getId(), 2, ActionType.SET_ASSIGNEE, 12,
				JSON.createObjectNode().put("value", "alice"), "Knows the code"));

		SuggestionQueries.Page page = queries.list(workspace, null, 0);

		assertThat(page.suggestions().get(0).actions()).containsExactly(new SuggestionQueries.ActionBrief("ADD_LABEL", "bug"),
				new SuggestionQueries.ActionBrief("SET_ASSIGNEE", "alice"));
		assertThat(page.suggestions().get(1).id()).isEqualTo(second.getId());
		assertThat(page.suggestions().get(1).actions()).isEmpty();
	}

	@Test
	void aSuggestionIsShownWithItsActionsItsDecisionAndTheirResults() {
		Suggestion suggestion = suggest(workspaceId, SuggestionStatus.APPROVED, PostgresTestConfig.NOW);
		SuggestedAction add = actions.save(SuggestedAction.of(suggestion.getId(), 1, ActionType.ADD_LABEL, 12,
				JSON.createObjectNode().put("value", "bug"), "It crashes"));
		actions.save(SuggestedAction.of(suggestion.getId(), 2, ActionType.REMOVE_LABEL, 12,
				JSON.createObjectNode().put("value", "feature"), "Replaced"));
		decisions.save(Decision.of(suggestion.getId(), Decision.Outcome.APPROVED, "ada", PostgresTestConfig.NOW, "ok"));
		results.save(ActionResult.of(add.getId(), ActionResult.Status.APPLIED, null, "req-1", PostgresTestConfig.NOW));

		SuggestionQueries.Detail detail = queries.get(workspace, suggestion.getId());

		assertThat(detail.status()).isEqualTo("APPROVED");
		assertThat(detail.runId()).isEqualTo(suggestion.getRunId());
		assertThat(detail.snapshot().get("title").asString()).isEqualTo("Crash");
		assertThat(detail.actions()).extracting(SuggestionQueries.ActionView::type).containsExactly("ADD_LABEL",
				"REMOVE_LABEL");
		assertThat(detail.actions().get(0).result().githubRequestId()).isEqualTo("req-1");
		assertThat(detail.actions().get(1).result()).isNull();
		assertThat(detail.decision().decidedBy()).isEqualTo("ada");
		assertThat(detail.currentIssue().changedSince()).isFalse();
	}

	@Test
	void theIssueAsItIsNowIsShownAndMarkedWhenItChangedSinceTheAgentLookedAtIt() {
		Suggestion suggestion = suggest(workspaceId, SuggestionStatus.PENDING, PostgresTestConfig.NOW);
		when(reader.getIssue(REPO, 12)).thenReturn(issue(12, "Crash", "Body", List.of("feature", "bug"), List.of(), 0));

		SuggestionQueries.CurrentIssue current = queries.get(workspace, suggestion.getId()).currentIssue();

		assertThat(current.changedSince()).isTrue();
		assertThat(current.issue().labels()).containsExactly("bug", "feature");
	}

	@Test
	void whenGitHubCannotBeAskedTheSuggestionIsStillShown() {
		Suggestion suggestion = suggest(workspaceId, SuggestionStatus.PENDING, PostgresTestConfig.NOW);
		when(reader.getIssue(REPO, 12)).thenThrow(mock(GitHubApiException.class));

		assertThat(queries.get(workspace, suggestion.getId()).currentIssue()).isNull();
	}

	@Test
	void aSuggestionOfAnotherWorkspaceIsNotFound() {
		UUID other = UUID.randomUUID();
		TenantFixtures.workspace(jdbc, other);
		Suggestion foreign = suggest(other, SuggestionStatus.PENDING, PostgresTestConfig.NOW);

		assertThatThrownBy(() -> queries.get(workspace, foreign.getId())).isInstanceOfSatisfying(ApiException.class,
				e -> assertThat(e.getStatusCode()).isEqualTo(HttpStatus.NOT_FOUND));
		assertThat(queries.list(workspace, null, 0).suggestions()).isEmpty();
	}
}
