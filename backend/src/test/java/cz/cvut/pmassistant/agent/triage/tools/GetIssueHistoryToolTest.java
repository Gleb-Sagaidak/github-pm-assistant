package cz.cvut.pmassistant.agent.triage.tools;

import static cz.cvut.pmassistant.agent.triage.TriageTestSupport.NOW;
import static cz.cvut.pmassistant.agent.triage.TriageTestSupport.REPO;
import static cz.cvut.pmassistant.agent.triage.TriageTestSupport.TARGET;
import static cz.cvut.pmassistant.agent.triage.TriageTestSupport.context;
import static cz.cvut.pmassistant.agent.triage.TriageTestSupport.json;
import static cz.cvut.pmassistant.agent.triage.TriageTestSupport.user;
import static org.assertj.core.api.Assertions.assertThat;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.verifyNoInteractions;
import static org.mockito.Mockito.when;

import java.time.Instant;
import java.util.ArrayList;
import java.util.List;
import java.util.Set;
import java.util.UUID;

import org.junit.jupiter.api.Test;

import cz.cvut.pmassistant.agent.RunContext;
import cz.cvut.pmassistant.agent.ToolOutcome;
import cz.cvut.pmassistant.github.GitHubReader;
import cz.cvut.pmassistant.github.http.GitHubApiException;
import cz.cvut.pmassistant.github.model.TimelineEvent;
import cz.cvut.pmassistant.tenant.WorkspaceRef;

import tools.jackson.databind.JsonNode;

/** Only who labelled and who assigned, the latest of it, and nothing from the comments. */
class GetIssueHistoryToolTest {

	private final GitHubReader reader = mock(GitHubReader.class);
	private final GetIssueHistoryTool tool = new GetIssueHistoryTool(reader, TARGET);

	private static TimelineEvent event(String kind, String actor, String label, String assignee, int minutesAgo) {
		Instant at = NOW.minusSeconds(60L * minutesAgo);
		return new TimelineEvent((long) minutesAgo, kind, user(actor), at,
				label == null ? null : new TimelineEvent.EventLabel(label, "ededed"),
				assignee == null ? null : user(assignee), null, kind.equals("commented") ? "Long discussion" : null);
	}

	private ToolOutcome call(int number) {
		return tool.execute(json("{\"number\":" + number + "}"), context());
	}

	@Test
	void labelAndAssigneeEventsAreShownOldestFirstWithWhoDidIt() {
		when(reader.getTimeline(REPO, 4)).thenReturn(List.of(
				event("labeled", "alice", "bug", null, 90), event("commented", "bob", null, null, 80),
				event("assigned", "alice", null, "bob", 70), event("closed", "bob", null, null, 10),
				event("unlabeled", "alice", "triage", null, 5)));

		JsonNode result = json(call(4).content());

		assertThat(result.get("events_total").asInt()).isEqualTo(3);
		JsonNode events = result.get("events");
		assertThat(events).hasSize(3);
		assertThat(events.get(0).get("event").asString()).isEqualTo("labeled");
		assertThat(events.get(0).get("by").asString()).isEqualTo("alice");
		assertThat(events.get(0).get("label").asString()).isEqualTo("bug");
		assertThat(events.get(1).get("assignee").asString()).isEqualTo("bob");
		assertThat(events.get(2).get("event").asString()).isEqualTo("unlabeled");
		assertThat(call(4).content()).doesNotContain("Long discussion");
	}

	@Test
	void onlyTheLatestEventsAreShownButTheTotalIsReported() {
		List<TimelineEvent> many = new ArrayList<>();
		for (int i = 1; i <= GetIssueHistoryTool.MAX_EVENTS + 5; i++) {
			many.add(event("labeled", "alice", "label-" + i, null, 1000 - i));
		}
		when(reader.getTimeline(REPO, 4)).thenReturn(many);

		JsonNode result = json(call(4).content());

		assertThat(result.get("events_total").asInt()).isEqualTo(GetIssueHistoryTool.MAX_EVENTS + 5);
		assertThat(result.get("events")).hasSize(GetIssueHistoryTool.MAX_EVENTS);
		assertThat(result.get("events").get(0).get("label").asString()).isEqualTo("label-6");
		assertThat(result.get("events").get(19).get("label").asString()).isEqualTo("label-25");
	}

	@Test
	void anIssueWithoutSuchEventsGivesAnEmptyList() {
		when(reader.getTimeline(REPO, 4)).thenReturn(List.of());

		assertThat(json(call(4).content()).get("events")).isEmpty();
	}

	@Test
	void anIssueThatDoesNotExistIsAnErrorForTheModel() {
		when(reader.getTimeline(REPO, 99)).thenThrow(new GitHubApiException.NotFound("Not Found", "GET", "/x", "r"));

		ToolOutcome outcome = call(99);

		assertThat(outcome.isError()).isTrue();
		assertThat(outcome.content()).contains("no issue #99");
	}

	@Test
	void aRepositoryOutsideTheWorkspaceIsRefusedWithoutAskingGitHub() {
		RunContext other = RunContext.forNewRun(new WorkspaceRef(UUID.randomUUID(), 11, Set.of(), null),
				context().clock());

		assertThat(tool.execute(json("{\"number\":4}"), other).isError()).isTrue();
		verifyNoInteractions(reader);
	}
}
