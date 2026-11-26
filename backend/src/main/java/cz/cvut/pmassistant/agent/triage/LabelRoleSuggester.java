package cz.cvut.pmassistant.agent.triage;

import java.time.Clock;
import java.util.ArrayList;
import java.util.HashMap;
import java.util.HashSet;
import java.util.List;
import java.util.Locale;
import java.util.Map;
import java.util.Set;
import java.util.UUID;

import org.springframework.stereotype.Component;

import cz.cvut.pmassistant.agent.AgentDefinition;
import cz.cvut.pmassistant.agent.AgentLoop;
import cz.cvut.pmassistant.agent.AgentRunRequest;
import cz.cvut.pmassistant.agent.AgentRunResult;
import cz.cvut.pmassistant.agent.FailureReason;
import cz.cvut.pmassistant.agent.FinalAnswerCheck;
import cz.cvut.pmassistant.agent.RunContext;
import cz.cvut.pmassistant.agent.RunLimits;
import cz.cvut.pmassistant.agent.UntrustedContent;
import cz.cvut.pmassistant.config.AppProperties;
import cz.cvut.pmassistant.github.model.RepoRef;
import cz.cvut.pmassistant.llm.model.ToolSpec;
import cz.cvut.pmassistant.tenant.WorkspaceRef;
import cz.cvut.pmassistant.tenant.labels.LabelRole;
import cz.cvut.pmassistant.tenant.labels.RoleSuggestion;

import tools.jackson.databind.JsonNode;
import tools.jackson.databind.json.JsonMapper;
import tools.jackson.databind.node.ArrayNode;
import tools.jackson.databind.node.ObjectNode;

/**
 * Suggests a role for every label of a repository, so the team lead does not have to classify them all from
 * scratch (the roles are confirmed by a person before any agent relies on them). One model call, run through
 * the same {@link AgentLoop} as every agent, so it has the same limits, the same schema check and the same
 * record of tokens and steps; it just has no tools to read with.
 * <p>
 * The label names and descriptions come from the repository and may say anything: they are passed to the model
 * as untrusted data, like the text of an issue.
 */
@Component
public class LabelRoleSuggester {

	public static final String AGENT_NAME = "label-role-suggester";
	static final String TOOL_NAME = "submit_label_roles";
	static final int MAX_DEFINITION_LENGTH = 300;

	private static final String SYSTEM_PROMPT = PromptResources.load("/prompt/label-roles-system.md")
			.replace("{{untrusted_note}}", UntrustedContent.PROMPT_NOTE);
	private static final JsonMapper JSON = JsonMapper.builder().build();

	/** A label to classify, with how many of the sampled recent issues carry it. */
	public record Candidate(String name, String description, int recentUses) {
	}

	/** What came of the model call. {@code runId} is the run that recorded it, in either case. */
	public sealed interface Outcome {

		UUID runId();

		record Suggested(UUID runId, List<RoleSuggestion> suggestions) implements Outcome {
		}

		record Failed(UUID runId, FailureReason reason, String detail) implements Outcome {
		}
	}

	private final AgentLoop loop;
	private final Clock clock;
	private final RunLimits limits;

	LabelRoleSuggester(AgentLoop loop, Clock clock, AppProperties properties) {
		this.loop = loop;
		this.clock = clock;
		// One answer, with room for one correction: three steps are plenty.
		this.limits = properties.triage().limits().toRunLimits().withMaxSteps(3);
	}

	/**
	 * @param sampleSize how many recent issues the use counts were taken from
	 * @param triggeredBy the user who asked, recorded with the run
	 */
	public Outcome suggest(WorkspaceRef workspace, UUID triggeredBy, RepoRef repo, List<Candidate> candidates,
			int sampleSize) {
		if (candidates.isEmpty()) {
			throw new IllegalArgumentException("A repository without labels has no roles to suggest");
		}
		AgentDefinition agent = new AgentDefinition(AGENT_NAME, SYSTEM_PROMPT, List.of(), terminalTool(candidates),
				limits, check(candidates));
		AgentRunRequest request = new AgentRunRequest(agent, message(repo, candidates, sampleSize), "MANUAL",
				triggeredBy, repo.githubRepoId(), null);
		RunContext context = RunContext.forNewRun(workspace, clock);

		AgentRunResult result = loop.run(request, context);

		if (result instanceof AgentRunResult.Completed completed) {
			return new Outcome.Suggested(context.runId(), read(completed.finalArguments()));
		}
		AgentRunResult.Failed failed = (AgentRunResult.Failed) result;
		return new Outcome.Failed(context.runId(), failed.reason(), failed.detail());
	}

	/** The terminal tool: one entry per label, the name from the list of the repository's labels. */
	static ToolSpec terminalTool(List<Candidate> candidates) {
		ArrayNode names = JSON.createArrayNode();
		candidates.forEach(candidate -> names.add(candidate.name()));
		ObjectNode name = JSON.createObjectNode().put("type", "string");
		name.set("enum", names);
		ArrayNode roles = JSON.createArrayNode();
		for (LabelRole role : LabelRole.values()) {
			roles.add(role.name());
		}
		ObjectNode role = JSON.createObjectNode().put("type", "string");
		role.set("enum", roles);
		ObjectNode definition = JSON.createObjectNode().put("description",
				"One sentence on when the label applies; for CATEGORY and PRIORITY only, otherwise null.");
		definition.set("type", JSON.createArrayNode().add("string").add("null"));
		ObjectNode rank = JSON.createObjectNode().put("description",
				"1 is the most urgent; for PRIORITY only, otherwise null.");
		rank.set("type", JSON.createArrayNode().add("integer").add("null"));

		ObjectNode properties = JSON.createObjectNode();
		properties.set("name", name);
		properties.set("role", role);
		properties.set("definition", definition);
		properties.set("priority_rank", rank);
		properties.set("reason", JSON.createObjectNode().put("type", "string").put("description",
				"A few words on why this role."));
		ObjectNode entry = JSON.createObjectNode().put("type", "object");
		entry.set("properties", properties);
		entry.set("required", JSON.createArrayNode().add("name").add("role").add("definition").add("priority_rank")
				.add("reason"));
		entry.put("additionalProperties", false);

		ObjectNode list = JSON.createObjectNode().put("type", "array");
		list.set("items", entry);
		ObjectNode root = JSON.createObjectNode().put("type", "object");
		root.set("properties", JSON.createObjectNode().set("labels", list));
		root.set("required", JSON.createArrayNode().add("labels"));
		root.put("additionalProperties", false);
		return new ToolSpec(TOOL_NAME, "Submit the role of every label of the repository. Call it exactly once.", root,
				true);
	}

	/** What the schema cannot say: every label exactly once, ranks that fit the roles, definitions where needed. */
	static FinalAnswerCheck check(List<Candidate> candidates) {
		return (arguments, context) -> {
			List<String> problems = new ArrayList<>();
			Set<String> seen = new HashSet<>();
			Map<Integer, String> ranks = new HashMap<>();
			for (JsonNode entry : arguments.get("labels")) {
				String name = entry.get("name").asString();
				LabelRole role = LabelRole.valueOf(entry.get("role").asString());
				if (!seen.add(name.toLowerCase(Locale.ROOT))) {
					problems.add("label '" + name + "' has more than one entry");
				}
				checkRank(name, role, entry.get("priority_rank"), ranks, problems);
				checkDefinition(name, role, entry.get("definition"), problems);
			}
			List<String> missing = candidates.stream().map(Candidate::name)
					.filter(name -> !seen.contains(name.toLowerCase(Locale.ROOT))).toList();
			if (!missing.isEmpty()) {
				problems.add("these labels have no entry: " + String.join(", ", missing));
			}
			return problems;
		};
	}

	private static void checkRank(String name, LabelRole role, JsonNode rank, Map<Integer, String> ranks,
			List<String> problems) {
		boolean hasRank = rank != null && !rank.isNull();
		if (role != LabelRole.PRIORITY) {
			if (hasRank) {
				problems.add("only a PRIORITY label has a rank, but '" + name + "' is " + role);
			}
			return;
		}
		if (!hasRank || rank.asInt() < 1) {
			problems.add("priority label '" + name + "' needs a rank of 1 or more");
			return;
		}
		String other = ranks.putIfAbsent(rank.asInt(), name);
		if (other != null) {
			problems.add("rank " + rank.asInt() + " is given to both '" + other + "' and '" + name + "'");
		}
	}

	private static void checkDefinition(String name, LabelRole role, JsonNode definition, List<String> problems) {
		boolean hasDefinition = definition != null && !definition.isNull() && !definition.asString().isBlank();
		if ((role == LabelRole.CATEGORY || role == LabelRole.PRIORITY) && !hasDefinition) {
			problems.add("label '" + name + "' is a " + role + " and needs a definition");
		}
		else if (hasDefinition && definition.asString().length() > MAX_DEFINITION_LENGTH) {
			problems.add("the definition of '" + name + "' is too long; keep it under " + MAX_DEFINITION_LENGTH
					+ " characters");
		}
	}

	private static String message(RepoRef repo, List<Candidate> candidates, int sampleSize) {
		ArrayNode labels = JSON.createArrayNode();
		for (Candidate candidate : candidates) {
			ObjectNode label = labels.addObject();
			label.put("name", candidate.name());
			label.put("description", candidate.description());
			label.put("used_by_recent_issues", candidate.recentUses());
		}
		return "Suggest a role for each of the " + candidates.size() + " labels of " + repo.fullName() + ". The "
				+ "number used_by_recent_issues says how many of its latest " + sampleSize + " issues carry the label.\n"
				+ UntrustedContent.wrap(labels.toString());
	}

	/** The suggestions of a completed run, which has passed the schema and the check. */
	private static List<RoleSuggestion> read(JsonNode finalArguments) {
		List<RoleSuggestion> suggestions = new ArrayList<>();
		for (JsonNode entry : finalArguments.get("labels")) {
			LabelRole role = LabelRole.valueOf(entry.get("role").asString());
			String definition = entry.get("definition").isNull() ? null : entry.get("definition").asString().strip();
			Integer rank = entry.get("priority_rank").isNull() ? null : entry.get("priority_rank").asInt();
			suggestions.add(new RoleSuggestion(entry.get("name").asString(), role, definition,
					role == LabelRole.PRIORITY ? rank : null));
		}
		return List.copyOf(suggestions);
	}
}
