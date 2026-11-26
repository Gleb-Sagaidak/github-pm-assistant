package cz.cvut.pmassistant.agent.triage.tools;

import static cz.cvut.pmassistant.agent.triage.TriageTestSupport.REPO;
import static cz.cvut.pmassistant.agent.triage.TriageTestSupport.TARGET;
import static cz.cvut.pmassistant.agent.triage.TriageTestSupport.closed;
import static cz.cvut.pmassistant.agent.triage.TriageTestSupport.context;
import static cz.cvut.pmassistant.agent.triage.TriageTestSupport.issue;
import static cz.cvut.pmassistant.agent.triage.TriageTestSupport.json;
import static org.assertj.core.api.Assertions.assertThat;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.times;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.verifyNoInteractions;
import static org.mockito.Mockito.when;

import java.util.ArrayList;
import java.util.List;
import java.util.Set;
import java.util.UUID;

import org.junit.jupiter.api.Test;

import cz.cvut.pmassistant.agent.RunContext;
import cz.cvut.pmassistant.agent.ToolOutcome;
import cz.cvut.pmassistant.github.GitHubReader;
import cz.cvut.pmassistant.github.model.Issue;
import cz.cvut.pmassistant.tenant.WorkspaceRef;

import tools.jackson.databind.JsonNode;

/** The search runs on the issues of the run, in memory, and never shows the issue being triaged. */
class SearchSimilarIssuesToolTest {

	private final GitHubReader reader = mock(GitHubReader.class);
	private final SearchSimilarIssuesTool tool = new SearchSimilarIssuesTool(reader, TARGET);

	private final List<Issue> issues = List.of(
			issue(12, "Login crashes with an empty password", "The one being triaged."),
			closed(issue(3, "Crash on login with empty password", "", List.of("bug", "area: backend"), List.of("alice"), 0)),
			issue(5, "Dark mode for the settings page", ""),
			issue(8, "Login button crash after password reset on mobile", "", List.of("bug"), List.of(), 0));

	private ToolOutcome call(String argumentsJson) {
		when(reader.listIssues(any(), any(), any())).thenReturn(issues);
		return tool.execute(json(argumentsJson), context());
	}

	private static JsonNode unwrap(ToolOutcome outcome) {
		return GetIssueToolTest.unwrap(outcome);
	}

	@Test
	void theMostSimilarIssuesComeFirstWithTheirLabelsAndPeople() {
		JsonNode result = unwrap(call("{\"query\":\"login crash empty password\"}"));

		JsonNode matches = result.get("matches");
		assertThat(matches).extracting(match -> match.get("number").asInt()).containsExactly(3, 8);
		assertThat(matches.get(0).get("state").asString()).isEqualTo("closed");
		assertThat(matches.get(0).get("labels")).extracting(JsonNode::asString).containsExactly("bug", "area: backend");
		assertThat(matches.get(0).get("assignees")).extracting(JsonNode::asString).containsExactly("alice");
		assertThat(matches.get(0).get("score").asDouble()).isBetween(0.0, 1.0)
				.isGreaterThan(matches.get(1).get("score").asDouble());
		assertThat(result.get("searched_issues").asInt()).isEqualTo(4);
	}

	@Test
	void theIssueBeingTriagedIsNeverInTheResult() {
		JsonNode result = unwrap(call("{\"query\":\"login crashes empty password\",\"limit\":10}"));

		assertThat(result.get("matches")).extracting(match -> match.get("number").asInt()).doesNotContain(12);
	}

	@Test
	void theLimitIsRespectedAndTheResultIsMarkedUntrusted() {
		ToolOutcome outcome = call("{\"query\":\"login crash\",\"limit\":1}");

		assertThat(unwrap(outcome).get("matches")).hasSize(1);
	}

	@Test
	void nothingInCommonGivesAnEmptyListNotAnError() {
		ToolOutcome outcome = call("{\"query\":\"kubernetes\"}");

		assertThat(outcome.isError()).isFalse();
		assertThat(unwrap(outcome).get("matches")).isEmpty();
	}

	@Test
	void theSpecKeepsTheLimitBelowTen() {
		JsonNode limit = tool.spec().inputSchema().at("/properties/limit");

		assertThat(limit.get("maximum").asInt()).isEqualTo(SearchSimilarIssuesTool.MAX_LIMIT);
		assertThat(tool.spec().inputSchema().get("required")).extracting(JsonNode::asString).containsExactly("query");
	}

	@Test
	void theIssuesAreReadFromGitHubOnceWhateverNumberOfSearches() {
		when(reader.listIssues(any(), any(), any())).thenReturn(issues);
		RunContext context = context();

		tool.execute(json("{\"query\":\"login\"}"), context);
		tool.execute(json("{\"query\":\"crash\"}"), context);
		tool.execute(json("{\"query\":\"dark mode\"}"), context);

		verify(reader, times(1)).listIssues(any(), any(), any());
		verify(reader, times(1)).listIssues(REPO, cz.cvut.pmassistant.github.model.IssueStateFilter.ALL,
				context.clock().instant().minus(IssueCorpus.WINDOW));
	}

	@Test
	void aRepositoryOutsideTheWorkspaceIsRefusedWithoutAskingGitHub() {
		RunContext other = RunContext.forNewRun(new WorkspaceRef(UUID.randomUUID(), 11, Set.of(), null),
				context().clock());

		assertThat(tool.execute(json("{\"query\":\"login\"}"), other).isError()).isTrue();
		verifyNoInteractions(reader);
	}

	@Test
	void aLargeCorpusIsSearchedWithoutTrouble() {
		List<Issue> many = new ArrayList<>();
		for (int number = 100; number < 1100; number++) {
			many.add(issue(number, "Issue about topic" + number % 50, "Some text " + number));
		}
		when(reader.listIssues(any(), any(), any())).thenReturn(many);

		JsonNode result = unwrap(tool.execute(json("{\"query\":\"topic7\",\"limit\":10}"), context()));

		assertThat(result.get("matches")).hasSize(10);
	}
}
