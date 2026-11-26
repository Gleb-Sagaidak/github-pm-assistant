package cz.cvut.pmassistant.agent.triage.tools;

import static cz.cvut.pmassistant.agent.triage.TriageTestSupport.REPO;
import static cz.cvut.pmassistant.agent.triage.TriageTestSupport.TARGET;
import static cz.cvut.pmassistant.agent.triage.TriageTestSupport.closed;
import static cz.cvut.pmassistant.agent.triage.TriageTestSupport.context;
import static cz.cvut.pmassistant.agent.triage.TriageTestSupport.issue;
import static cz.cvut.pmassistant.agent.triage.TriageTestSupport.json;
import static cz.cvut.pmassistant.agent.triage.TriageTestSupport.user;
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
import cz.cvut.pmassistant.github.GitHubReader;
import cz.cvut.pmassistant.github.model.Issue;
import cz.cvut.pmassistant.github.model.User;
import cz.cvut.pmassistant.tenant.WorkspaceRef;

import tools.jackson.databind.JsonNode;

/** Experience and load of the people who can take an issue, counted in code. */
class GetAssigneeCandidatesToolTest {

	private final GitHubReader reader = mock(GitHubReader.class);
	private final GetAssigneeCandidatesTool tool = new GetAssigneeCandidatesTool(reader, TARGET);

	private static Issue assigned(int number, boolean isClosed, String... logins) {
		Issue open = issue(number, "Issue " + number, "", List.of(), List.of(logins), 0);
		return isClosed ? closed(open) : open;
	}

	private JsonNode call() {
		return json(tool.execute(json("{}"), context()).content());
	}

	@Test
	void collaboratorsAreRankedByClosedIssuesThenByCurrentLoad() {
		when(reader.listCollaborators(REPO)).thenReturn(List.of(user("alice"), user("bob"), user("dave")));
		when(reader.listIssues(any(), any(), any())).thenReturn(List.of(
				assigned(1, true, "alice"), assigned(2, true, "Alice"), assigned(3, true, "bob"),
				assigned(4, false, "alice"), assigned(5, false, "carol"), assigned(6, false, "bob", "alice")));

		JsonNode candidates = call().get("candidates");

		assertThat(candidates).hasSize(2);
		assertThat(candidates.get(0).get("login").asString()).isEqualTo("alice");
		assertThat(candidates.get(0).get("closed_assigned").asInt()).isEqualTo(2);
		assertThat(candidates.get(0).get("open_assigned").asInt()).isEqualTo(2);
		assertThat(candidates.get(1).get("login").asString()).isEqualTo("bob");
		assertThat(candidates.get(1).get("closed_assigned").asInt()).isEqualTo(1);
		assertThat(candidates.get(1).get("open_assigned").asInt()).isEqualTo(1);
	}

	@Test
	void peopleWhoAreNotCollaboratorsAreNeverCandidates() {
		when(reader.listCollaborators(REPO)).thenReturn(List.of(user("alice")));
		when(reader.listIssues(any(), any(), any())).thenReturn(List.of(assigned(5, true, "carol")));

		assertThat(call().get("candidates")).isEmpty();
	}

	@Test
	void collaboratorsWithoutHistoryAreListedSoTheModelKnowsWhoCanBeAssigned() {
		when(reader.listCollaborators(REPO)).thenReturn(List.of(user("zoe"), user("alice"), user("dave")));
		when(reader.listIssues(any(), any(), any())).thenReturn(List.of(assigned(1, true, "alice")));

		JsonNode result = call();

		assertThat(result.get("candidates")).hasSize(1);
		assertThat(result.get("without_history")).extracting(JsonNode::asString).containsExactly("dave", "zoe");
	}

	@Test
	void onlyTheBestTenAreShown() {
		List<User> people = new ArrayList<>();
		List<Issue> issues = new ArrayList<>();
		for (int i = 1; i <= 12; i++) {
			people.add(user("dev" + i));
			issues.add(assigned(i, true, "dev" + i));
		}
		when(reader.listCollaborators(REPO)).thenReturn(people);
		when(reader.listIssues(any(), any(), any())).thenReturn(issues);

		assertThat(call().get("candidates")).hasSize(GetAssigneeCandidatesTool.MAX_CANDIDATES);
	}

	@Test
	void theIssuesAreSharedWithTheOtherToolsOfTheRun() {
		when(reader.listCollaborators(REPO)).thenReturn(List.of(user("alice")));
		when(reader.listIssues(any(), any(), any())).thenReturn(List.of(assigned(1, true, "alice")));
		RunContext context = context();

		tool.execute(json("{}"), context);
		tool.execute(json("{}"), context);
		IssueCorpus.of(reader, REPO, context);

		verify(reader, times(1)).listIssues(any(), any(), any());
		verify(reader, times(1)).listCollaborators(REPO);
	}

	@Test
	void aRepositoryOutsideTheWorkspaceIsRefusedWithoutAskingGitHub() {
		RunContext other = RunContext.forNewRun(new WorkspaceRef(UUID.randomUUID(), 11, Set.of(), null),
				context().clock());

		assertThat(tool.execute(json("{}"), other).isError()).isTrue();
		verifyNoInteractions(reader);
	}
}
