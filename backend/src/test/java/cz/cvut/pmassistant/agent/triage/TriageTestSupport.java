package cz.cvut.pmassistant.agent.triage;

import java.time.Clock;
import java.time.Instant;
import java.time.ZoneOffset;
import java.util.List;
import java.util.Set;
import java.util.UUID;

import cz.cvut.pmassistant.agent.AgentDefinition;
import cz.cvut.pmassistant.agent.AgentLoop;
import cz.cvut.pmassistant.agent.AgentRunRequest;
import cz.cvut.pmassistant.agent.AgentRunResult;
import cz.cvut.pmassistant.agent.RecordingRunRecorder;
import cz.cvut.pmassistant.agent.RunContext;
import cz.cvut.pmassistant.agent.RunLimits;
import cz.cvut.pmassistant.github.model.Comment;
import cz.cvut.pmassistant.github.model.Issue;
import cz.cvut.pmassistant.github.model.IssueState;
import cz.cvut.pmassistant.github.model.Label;
import cz.cvut.pmassistant.github.model.PullRequestRef;
import cz.cvut.pmassistant.github.model.RepoRef;
import cz.cvut.pmassistant.github.model.User;
import cz.cvut.pmassistant.llm.fake.ScriptedLlmClient;
import cz.cvut.pmassistant.llm.model.LlmResponse;
import cz.cvut.pmassistant.llm.model.ToolSpec;
import cz.cvut.pmassistant.llm.model.Usage;
import cz.cvut.pmassistant.tenant.WorkspaceRef;
import cz.cvut.pmassistant.tenant.labels.LabelRole;
import cz.cvut.pmassistant.tenant.labels.LabelSnapshot;
import cz.cvut.pmassistant.tenant.labels.LabelSnapshot.Entry;

import tools.jackson.databind.JsonNode;
import tools.jackson.databind.json.JsonMapper;

/** Label schemes of two imaginary teams, and a way to ask a terminal tool whether it accepts an answer. */
public final class TriageTestSupport {

	public static final JsonMapper JSON = JsonMapper.builder().build();
	public static final Instant NOW = Instant.parse("2026-11-25T10:00:00Z");
	public static final UUID WORKSPACE_ID = UUID.fromString("00000000-0000-0000-0000-000000000042");
	public static final RepoRef REPO = new RepoRef(4242, "cvut-team", "pm");
	/** The issue the tests triage. */
	public static final TriageTarget TARGET = new TriageTarget(REPO, 12);

	private TriageTestSupport() {
	}

	public static JsonNode json(String text) {
		return JSON.readTree(text);
	}

	/** The default GitHub style: bug and feature, priorities by words, an area label. */
	public static LabelSnapshot wordLabels() {
		return new LabelSnapshot(List.of(
				new Entry("bug", "Something is broken", LabelRole.CATEGORY, "Something does not work as documented", null),
				new Entry("feature", "A new capability", LabelRole.CATEGORY, "A request for new behaviour", null),
				new Entry("high", "Needs attention", LabelRole.PRIORITY, "Blocks users, fix this sprint", 1),
				new Entry("low", null, LabelRole.PRIORITY, "Can wait", 2),
				new Entry("area: backend", null, LabelRole.TOPIC, null, null)));
	}

	/** Another team: slashes in category names, P1..P3, a team label. */
	public static LabelSnapshot slashLabels() {
		return new LabelSnapshot(List.of(
				new Entry("type/bug", null, LabelRole.CATEGORY, "A defect", null),
				new Entry("type/chore", null, LabelRole.CATEGORY, "Maintenance with no visible change", null),
				new Entry("P1", null, LabelRole.PRIORITY, "Production is down", 1),
				new Entry("P2", null, LabelRole.PRIORITY, "Important", 2),
				new Entry("P3", null, LabelRole.PRIORITY, "Nice to have", 3),
				new Entry("team-api", null, LabelRole.TOPIC, null, null)));
	}

	/** Only a category: no priorities, no topics. */
	public static LabelSnapshot categoriesOnly() {
		return new LabelSnapshot(List.of(
				new Entry("bug", null, LabelRole.CATEGORY, "Something is broken", null)));
	}

	public static WorkspaceRef workspace() {
		return new WorkspaceRef(WORKSPACE_ID, 11, Set.of(REPO), null);
	}

	public static User user(String login) {
		return new User(Math.abs(login.hashCode()), login, null);
	}

	public static Label label(String name) {
		return new Label(Math.abs(name.hashCode()), name, "ededed", null);
	}

	/** An open issue of {@link #REPO}; {@code comments} is the count GitHub reports, not a list. */
	public static Issue issue(int number, String title, String body, List<String> labels, List<String> assignees,
			int comments) {
		return new Issue(1000 + number, number, title, body, IssueState.OPEN, null, user("reporter"),
				labels.stream().map(TriageTestSupport::label).toList(),
				assignees.stream().map(TriageTestSupport::user).toList(), null, comments,
				NOW.minusSeconds(86_400L * number), NOW.minusSeconds(3600L * number), null, null, null);
	}

	public static Issue issue(int number, String title, String body) {
		return issue(number, title, body, List.of(), List.of(), 0);
	}

	public static Issue closed(Issue issue) {
		return new Issue(issue.id(), issue.number(), issue.title(), issue.body(), IssueState.CLOSED, "completed",
				issue.user(), issue.labels(), issue.assignees(), null, issue.comments(), issue.createdAt(),
				issue.updatedAt(), issue.updatedAt(), null, null);
	}

	public static Issue pullRequest(int number) {
		Issue plain = issue(number, "A pull request", "");
		return new Issue(plain.id(), number, plain.title(), plain.body(), IssueState.OPEN, null, plain.user(),
				List.of(), List.of(), null, 0, plain.createdAt(), plain.updatedAt(), null, null,
				new PullRequestRef("https://api.github.com/repos/cvut-team/pm/pulls/" + number));
	}

	public static Comment comment(String author, String body, int minutesAgo) {
		return new Comment(minutesAgo, body, user(author), "MEMBER", NOW.minusSeconds(60L * minutesAgo), null, null);
	}

	public static RunContext context() {
		return RunContext.forNewRun(workspace(), Clock.fixed(NOW, ZoneOffset.UTC));
	}

	/**
	 * Whether a terminal tool lets an answer through the schema. Runs a real loop on a scripted model that gives
	 * the same answer twice, so an invalid answer ends in a failure and a valid one in a completion.
	 */
	public static boolean accepts(ToolSpec terminal, String answerJson) {
		LlmResponse answer = LlmResponse.ofToolCall("a", terminal.name(), json(answerJson), new Usage(1, 1, 0));
		ScriptedLlmClient llm = ScriptedLlmClient.of(answer, answer);
		AgentDefinition agent = new AgentDefinition("test-agent", "You triage issues.", List.of(), terminal,
				RunLimits.standard());
		AgentRunResult result = new AgentLoop(llm, new RecordingRunRecorder())
				.run(AgentRunRequest.manual(agent, "go"), context());
		return result instanceof AgentRunResult.Completed;
	}
}
