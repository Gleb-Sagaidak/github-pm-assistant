package cz.cvut.pmassistant.agent.triage.tools;

import java.util.List;
import java.util.Optional;
import java.util.Set;

import cz.cvut.pmassistant.agent.RunContext;
import cz.cvut.pmassistant.agent.Tool;
import cz.cvut.pmassistant.agent.ToolOutcome;
import cz.cvut.pmassistant.agent.triage.TriageTarget;
import cz.cvut.pmassistant.github.CachingGitHubReader;
import cz.cvut.pmassistant.github.GitHubReader;
import cz.cvut.pmassistant.github.http.GitHubApiException;
import cz.cvut.pmassistant.github.model.TimelineEvent;
import cz.cvut.pmassistant.llm.model.ToolSpec;

import tools.jackson.databind.JsonNode;
import tools.jackson.databind.node.ArrayNode;
import tools.jackson.databind.node.ObjectNode;

/**
 * Who labelled and assigned an issue, and when. Only those four kinds of event are shown, and only the latest
 * {@value #MAX_EVENTS}: it answers "how did people triage this issue so far", not "what happened to it".
 */
public final class GetIssueHistoryTool implements Tool {

	static final int MAX_EVENTS = 20;
	private static final Set<String> SHOWN = Set.of("labeled", "unlabeled", "assigned", "unassigned");

	private static final ToolSpec SPEC = ToolJson.spec("get_issue_history", """
			Shows how an issue was labelled and assigned over time: who added or removed which label and who \
			assigned or unassigned whom, oldest first, the latest 20 such events. Use it on a similar issue to see \
			how the team triaged it, or on the issue you are triaging to see if somebody has already started. It \
			does not show comments, edits or other events, and works only on issues of this repository.""", """
			{"type":"object",
			 "properties":{"number":{"type":"integer","minimum":1,"description":"The number of the issue."}},
			 "required":["number"],"additionalProperties":false}""");

	private final GitHubReader reader;
	private final TriageTarget target;

	public GetIssueHistoryTool(GitHubReader reader, TriageTarget target) {
		this.reader = reader;
		this.target = target;
	}

	@Override
	public ToolSpec spec() {
		return SPEC;
	}

	@Override
	public ToolOutcome execute(JsonNode arguments, RunContext context) {
		Optional<ToolOutcome> refused = context.refuseForeignRepo(target.repo());
		if (refused.isPresent()) {
			return refused.get();
		}
		int number = arguments.get("number").asInt();
		List<TimelineEvent> timeline;
		try {
			timeline = new CachingGitHubReader(reader, context.cache()).getTimeline(target.repo(), number);
		}
		catch (GitHubApiException.NotFound e) {
			return ToolOutcome.error("There is no issue #" + number + " in " + target.repo().fullName());
		}
		List<TimelineEvent> shown = timeline.stream().filter(event -> SHOWN.contains(event.event())).toList();

		ObjectNode result = ToolJson.object();
		result.put("number", number);
		result.put("events_total", shown.size());
		ArrayNode events = result.putArray("events");
		for (TimelineEvent event : shown.subList(Math.max(0, shown.size() - MAX_EVENTS), shown.size())) {
			ObjectNode entry = events.addObject();
			entry.put("event", event.event());
			entry.put("by", event.actor() == null ? null : event.actor().login());
			entry.put("at", ToolJson.time(event.createdAt()));
			if (event.label() != null) {
				entry.put("label", event.label().name());
			}
			if (event.assignee() != null) {
				entry.put("assignee", event.assignee().login());
			}
		}
		return ToolJson.plain(result);
	}
}
