package cz.cvut.pmassistant.agent.triage.tools;

import java.util.Comparator;
import java.util.HashMap;
import java.util.List;
import java.util.Locale;
import java.util.Map;
import java.util.Optional;

import cz.cvut.pmassistant.agent.RunContext;
import cz.cvut.pmassistant.agent.Tool;
import cz.cvut.pmassistant.agent.ToolOutcome;
import cz.cvut.pmassistant.agent.triage.TriageTarget;
import cz.cvut.pmassistant.github.CachingGitHubReader;
import cz.cvut.pmassistant.github.GitHubReader;
import cz.cvut.pmassistant.github.model.Issue;
import cz.cvut.pmassistant.github.model.IssueState;
import cz.cvut.pmassistant.github.model.User;
import cz.cvut.pmassistant.llm.model.ToolSpec;

import tools.jackson.databind.JsonNode;
import tools.jackson.databind.node.ArrayNode;
import tools.jackson.databind.node.ObjectNode;

/**
 * Who could take an issue: the collaborators of the repository with how many issues each has closed and has open
 * now. The history of resolved issues is a signal for who knows an area (Anvik et al.); the counting is done
 * here in code, not by the model. A person who can be assigned but has no history is still listed, so the model
 * knows the whole set of valid logins.
 */
public final class GetAssigneeCandidatesTool implements Tool {

	static final int MAX_CANDIDATES = 10;
	static final int MAX_WITHOUT_HISTORY = 20;

	private static final ToolSpec SPEC = ToolJson.spec("get_assignee_candidates", """
			Lists the people who can be assigned to an issue of this repository (its collaborators) with how many \
			issues each of them has closed and how many are open and assigned to them now, the most experienced \
			and least busy first. Use it when you want to suggest an assignee. It does not know who is an expert in \
			which area: look at similar issues (search_similar_issues shows their assignees) for that. Assigning \
			is optional: if nobody clearly fits, give null.""", """
			{"type":"object","properties":{},"additionalProperties":false}""");

	private record Counts(int closed, int open) {
	}

	private final GitHubReader reader;
	private final TriageTarget target;

	public GetAssigneeCandidatesTool(GitHubReader reader, TriageTarget target) {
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
		List<User> collaborators = new CachingGitHubReader(reader, context.cache()).listCollaborators(target.repo());
		Map<String, Counts> counts = count(IssueCorpus.of(reader, target.repo(), context).issues());

		List<User> withHistory = collaborators.stream()
				.filter(user -> counts.containsKey(key(user.login()))).toList();
		List<User> best = withHistory.stream().sorted(
				Comparator.comparingInt((User user) -> counts.get(key(user.login())).closed()).reversed()
						.thenComparingInt(user -> counts.get(key(user.login())).open())
						.thenComparing(user -> key(user.login())))
				.limit(MAX_CANDIDATES).toList();

		ObjectNode result = ToolJson.object();
		ArrayNode candidates = result.putArray("candidates");
		for (User user : best) {
			Counts count = counts.get(key(user.login()));
			ObjectNode entry = candidates.addObject();
			entry.put("login", user.login());
			entry.put("closed_assigned", count.closed());
			entry.put("open_assigned", count.open());
		}
		ArrayNode others = result.putArray("without_history");
		collaborators.stream().filter(user -> !withHistory.contains(user)).map(User::login).sorted()
				.limit(MAX_WITHOUT_HISTORY).forEach(others::add);
		return ToolJson.plain(result);
	}

	/** Closed and open issues per assignee, by lower-case login. */
	private static Map<String, Counts> count(List<Issue> issues) {
		Map<String, Counts> counts = new HashMap<>();
		for (Issue issue : issues) {
			boolean closed = issue.state() == IssueState.CLOSED;
			for (User assignee : issue.assignees()) {
				counts.merge(key(assignee.login()), new Counts(closed ? 1 : 0, closed ? 0 : 1),
						(a, b) -> new Counts(a.closed() + b.closed(), a.open() + b.open()));
			}
		}
		return counts;
	}

	private static String key(String login) {
		return login.toLowerCase(Locale.ROOT);
	}
}
