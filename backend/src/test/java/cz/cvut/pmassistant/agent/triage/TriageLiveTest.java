package cz.cvut.pmassistant.agent.triage;

import static org.assertj.core.api.Assertions.assertThat;
import static org.junit.jupiter.api.Assumptions.assumeTrue;

import java.io.IOException;
import java.io.Reader;
import java.nio.file.Files;
import java.nio.file.Path;
import java.time.Clock;
import java.time.Duration;
import java.time.Instant;
import java.time.LocalDate;
import java.util.ArrayList;
import java.util.Arrays;
import java.util.HashMap;
import java.util.List;
import java.util.Locale;
import java.util.Map;
import java.util.Set;
import java.util.UUID;

import org.junit.jupiter.api.BeforeAll;
import org.junit.jupiter.api.Tag;
import org.junit.jupiter.api.Test;
import org.springframework.ai.openai.OpenAiChatModel;
import org.springframework.ai.openai.OpenAiChatOptions;
import org.yaml.snakeyaml.Yaml;

import cz.cvut.pmassistant.LiveConfig;
import cz.cvut.pmassistant.agent.AgentDefinition;
import cz.cvut.pmassistant.agent.AgentLoop;
import cz.cvut.pmassistant.agent.AgentRunRecorder;
import cz.cvut.pmassistant.agent.AgentRunRequest;
import cz.cvut.pmassistant.agent.AgentRunResult;
import cz.cvut.pmassistant.agent.FailureReason;
import cz.cvut.pmassistant.agent.RunContext;
import cz.cvut.pmassistant.agent.RunLimits;
import cz.cvut.pmassistant.config.AppProperties;
import cz.cvut.pmassistant.github.GitHubClients;
import cz.cvut.pmassistant.github.GitHubReader;
import cz.cvut.pmassistant.github.auth.AppJwtFactory;
import cz.cvut.pmassistant.github.http.RetryExecutor;
import cz.cvut.pmassistant.github.model.Issue;
import cz.cvut.pmassistant.github.model.IssueStateFilter;
import cz.cvut.pmassistant.github.model.Label;
import cz.cvut.pmassistant.github.model.RepoRef;
import cz.cvut.pmassistant.llm.LlmClient;
import cz.cvut.pmassistant.llm.gateway.GatewayLlmClient;
import cz.cvut.pmassistant.llm.gateway.OpenAiErrorClassifier;
import cz.cvut.pmassistant.llm.gateway.OutputLimit;
import cz.cvut.pmassistant.llm.model.Usage;
import cz.cvut.pmassistant.tenant.WorkspaceRef;
import cz.cvut.pmassistant.tenant.labels.LabelRole;
import cz.cvut.pmassistant.tenant.labels.LabelSnapshot;
import cz.cvut.pmassistant.tenant.labels.RoleSuggestion;

/**
 * Manual check of the whole triage against a real model and a real repository: it suggests roles for the labels
 * (or reads them from a file), then triages a few issues and prints what the agent did, what it cost and what it
 * suggested. It only reads from GitHub and changes nothing. The numbers it prints are what the evaluation budget
 * is based on. It is NOT part of the normal build (tag {@code live}); run it with
 *
 * <pre>
 * ./mvnw test -Plive -Dtest=TriageLiveTest
 * </pre>
 *
 * Settings come from environment variables or the repository's {@code .env} file:
 * <ul>
 * <li>{@code LLM_MODEL}, {@code LLM_BASE_URL}, {@code LLM_API_KEY}, {@code APP_LLM_MAX_TOKENS_PARAMETER}: the
 * model, as for {@code LlmLiveSmokeTest} (without {@code LLM_MODEL} the test is skipped);</li>
 * <li>{@code GITHUB_APP_CLIENT_ID}, {@code GITHUB_APP_PRIVATE_KEY_PATH}, {@code LIVE_GITHUB_INSTALLATION_ID},
 * {@code LIVE_GITHUB_REPO}: the App and the test repository, as for {@code GitHubLiveSmokeTest};</li>
 * <li>{@code LIVE_TRIAGE_ISSUES}: comma-separated issue numbers; by default the five most recent open issues;</li>
 * <li>{@code LIVE_TRIAGE_ROLES_FILE}: a YAML file of label roles in the format of {@code dev-label-roles.yaml};
 * without it a model suggests the roles first, which checks that part too;</li>
 * <li>{@code LIVE_TRIAGE_MAX_SECONDS}: time limit of one run, default 300 (local models are slow).</li>
 * </ul>
 */
@Tag("live")
class TriageLiveTest {

	private static final String API_URL = "https://api.github.com";
	private static final String API_VERSION = "2026-03-10";

	private static LiveConfig config;
	private static LlmClient llm;
	private static GitHubReader reader;
	private static RepoRef repo;
	private static WorkspaceRef workspace;
	private static AppProperties properties;

	@BeforeAll
	static void connect() {
		config = new LiveConfig();
		assumeTrue(config.get("LLM_MODEL") != null && config.get("LIVE_GITHUB_INSTALLATION_ID") != null
				&& config.get("LIVE_GITHUB_REPO") != null,
				"LLM_MODEL, LIVE_GITHUB_INSTALLATION_ID and LIVE_GITHUB_REPO are not all set: live triage test skipped");
		llm = connectModel();

		Clock clock = Clock.systemUTC();
		long installationId = Long.parseLong(config.require("LIVE_GITHUB_INSTALLATION_ID"));
		GitHubClients clients = new GitHubClients(API_URL, API_VERSION, AppJwtFactory.fromPemFile(
				config.require("GITHUB_APP_CLIENT_ID"), config.path("GITHUB_APP_PRIVATE_KEY_PATH"), clock), clock,
				RetryExecutor.standard());
		reader = clients.readerFor(installationId);
		String[] fullName = config.require("LIVE_GITHUB_REPO").split("/", 2);
		repo = new RepoRef(reader.getRepository(fullName[0], fullName[1]).id(), fullName[0], fullName[1]);
		workspace = new WorkspaceRef(UUID.randomUUID(), installationId, Set.of(repo), null);

		long seconds = config.get("LIVE_TRIAGE_MAX_SECONDS") == null ? 300
				: Long.parseLong(config.get("LIVE_TRIAGE_MAX_SECONDS"));
		properties = new AppProperties(
				new AppProperties.Github("1", "slug", "key.pem", "cid", "secret", null, API_VERSION),
				new AppProperties.Llm("http://localhost/v1", null, config.require("LLM_MODEL")),
				new AppProperties.Defaults(1_000_000, 2, Duration.ofMinutes(15)),
				new AppProperties.Triage(new AppProperties.Limits(10, Duration.ofSeconds(seconds), 100_000,
						Duration.ofSeconds(30), 4096)));
	}

	private static LlmClient connectModel() {
		String baseUrl = config.get("LLM_BASE_URL") != null ? config.get("LLM_BASE_URL") : "https://api.openai.com/v1";
		String model = config.require("LLM_MODEL");
		boolean completionTokens = "max_completion_tokens".equals(config.get("APP_LLM_MAX_TOKENS_PARAMETER"));
		System.out.println("[live] model " + model + " at " + baseUrl);
		OpenAiChatModel chatModel = OpenAiChatModel.builder().options(OpenAiChatOptions.builder()
				.baseUrl(baseUrl)
				.apiKey(config.get("LLM_API_KEY") == null ? "" : config.get("LLM_API_KEY"))
				.model(model)
				.timeout(Duration.ofSeconds(300))
				.maxRetries(2)
				.build()).build();
		return new GatewayLlmClient(chatModel, model, new OpenAiErrorClassifier(),
				completionTokens ? OutputLimit.maxCompletionTokens() : OutputLimit.maxTokens());
	}

	/** Keeps the steps and the end of a run so that the test can print them. */
	private static final class Trace implements AgentRunRecorder {

		final List<String> steps = new ArrayList<>();
		RunFinish finish;

		@Override
		public void started(RunStart start) {
		}

		@Override
		public void llmStep(UUID runId, LlmStep step) {
			steps.add("model call " + step.usage().inputTokens() + "+" + step.usage().outputTokens() + " tokens, "
					+ step.duration().toMillis() + " ms");
		}

		@Override
		public void toolStep(UUID runId, ToolStep step) {
			steps.add("tool " + step.toolName() + " " + step.arguments() + (step.isError() ? " ERROR" : "") + " ("
					+ step.duration().toMillis() + " ms)");
		}

		@Override
		public void finished(UUID runId, RunFinish result) {
			finish = result;
		}
	}

	@Test
	void aModelSuggestsRolesForTheLabelsOfTheRepository() {
		List<Label> labels = reader.listLabels(repo);
		assumeTrue(!labels.isEmpty(), "the repository has no labels");

		List<RoleSuggestion> suggestions = suggestRoles(labels);

		System.out.println("[live] suggested roles for " + labels.size() + " labels:");
		suggestions.forEach(s -> System.out.println("[live]   " + s.name() + " -> " + s.role()
				+ (s.priorityRank() == null ? "" : " #" + s.priorityRank())
				+ (s.definition() == null ? "" : " | " + s.definition())));
		assertThat(suggestions).extracting(RoleSuggestion::name)
				.containsExactlyInAnyOrderElementsOf(labels.stream().map(Label::name).toList());
	}

	@Test
	void theChosenIssuesAreTriagedAndTheCostIsReported() {
		LabelSnapshot snapshot = snapshot(reader.listLabels(repo));
		assumeTrue(!snapshot.labels().isEmpty(), "no label has a role an agent may use");
		System.out.println("[live] labels the agent may use: " + snapshot.labels().stream()
				.map(entry -> entry.name() + " (" + entry.role().name().toLowerCase(Locale.ROOT) + ")").toList());
		RunLimits limits = properties.triage().limits().toRunLimits();

		int completed = 0;
		int internalErrors = 0;
		long steps = 0;
		long tokens = 0;
		long millis = 0;
		List<Integer> numbers = issueNumbers();
		for (int number : numbers) {
			TriageTarget target = new TriageTarget(repo, number);
			Issue issue = reader.getIssue(repo, number);
			Trace trace = new Trace();
			AgentDefinition agent = TriageAgentFactory.create(reader, target, snapshot, limits);
			RunContext context = RunContext.forNewRun(workspace, Clock.systemUTC());
			Instant started = Instant.now();

			AgentRunResult result = new AgentLoop(llm, trace).run(new AgentRunRequest(agent,
					TriagePromptBuilder.firstMessage(target, LocalDate.now()), "MANUAL", null, repo.githubRepoId(),
					null), context);

			long took = Duration.between(started, Instant.now()).toMillis();
			Usage usage = trace.finish.usage();
			System.out.println("[live] ---- #" + number + " \"" + issue.title() + "\"");
			trace.steps.forEach(step -> System.out.println("[live]   " + step));
			System.out.println("[live]   model calls " + trace.finish.llmSteps() + ", tokens " + usage.inputTokens() + " in / "
					+ usage.outputTokens() + " out (" + usage.cacheReadTokens() + " cached), repeated calls "
					+ trace.finish.repeatedCalls() + ", " + took + " ms");
			if (result instanceof AgentRunResult.Completed done) {
				completed++;
				TriageResult suggestion = TriageResult.parse(done.finalArguments());
				System.out.println("[live]   suggestion: " + done.finalArguments());
				TriageActionPlanner.plan(suggestion, IssueSnapshot.from(issue), snapshot)
						.forEach(action -> System.out.println("[live]   would " + action.type() + " " + action.value()));
			}
			else {
				AgentRunResult.Failed failed = (AgentRunResult.Failed) result;
				internalErrors += failed.reason() == FailureReason.INTERNAL_ERROR ? 1 : 0;
				System.out.println("[live]   FAILED " + failed.reason() + ": " + failed.detail());
			}
			steps += trace.finish.llmSteps();
			tokens += usage.totalTokens();
			millis += took;
		}

		System.out.printf(Locale.ROOT, "[live] ==== %d of %d runs completed; per run: %.1f model calls, %d tokens, %.1f s%n",
				completed, numbers.size(), (double) steps / numbers.size(), tokens / numbers.size(),
				millis / 1000.0 / numbers.size());
		assertThat(internalErrors).as("runs that ended in an unexpected error").isZero();
		assertThat(completed).as("runs that produced a valid suggestion").isGreaterThan(0);
	}

	/** The roles of the labels: from the file if one is given, otherwise as a model suggests them. */
	private static LabelSnapshot snapshot(List<Label> labels) {
		List<RoleSuggestion> roles = config.get("LIVE_TRIAGE_ROLES_FILE") != null
				? rolesFromFile(config.path("LIVE_TRIAGE_ROLES_FILE")) : suggestRoles(labels);
		Map<String, Label> byName = new HashMap<>();
		labels.forEach(label -> byName.put(label.name().toLowerCase(Locale.ROOT), label));
		List<LabelSnapshot.Entry> entries = new ArrayList<>();
		for (RoleSuggestion role : roles) {
			Label label = byName.get(role.name().toLowerCase(Locale.ROOT));
			if (label != null && role.role() != LabelRole.IGNORE) {
				String definition = role.definition() != null ? role.definition() : label.description();
				entries.add(new LabelSnapshot.Entry(label.name(), label.description(), role.role(), definition,
						role.priorityRank()));
			}
		}
		return new LabelSnapshot(entries);
	}

	private static List<RoleSuggestion> suggestRoles(List<Label> labels) {
		LabelUsage usage = LabelUsage.of(reader, repo, Instant.now());
		List<LabelRoleSuggester.Candidate> candidates = labels.stream().map(label -> new LabelRoleSuggester.Candidate(
				label.name(), label.description(), usage.uses(label.name()))).toList();
		LabelRoleSuggester suggester = new LabelRoleSuggester(new AgentLoop(llm, new Trace()), Clock.systemUTC(),
				properties);
		LabelRoleSuggester.Outcome outcome = suggester.suggest(workspace, null, repo, candidates, usage.sampleSize());
		assertThat(outcome).as("the model's suggestion of roles").isInstanceOf(LabelRoleSuggester.Outcome.Suggested.class);
		return ((LabelRoleSuggester.Outcome.Suggested) outcome).suggestions();
	}

	@SuppressWarnings("unchecked")
	private static List<RoleSuggestion> rolesFromFile(Path file) {
		try (Reader in = Files.newBufferedReader(file)) {
			Map<String, Object> root = new Yaml().load(in);
			Map<String, Map<String, Object>> labels = (Map<String, Map<String, Object>>) root.get("labels");
			List<RoleSuggestion> roles = new ArrayList<>();
			labels.forEach((name, settings) -> roles.add(new RoleSuggestion(name,
					LabelRole.valueOf(String.valueOf(settings.get("role"))),
					settings.get("definition") == null ? null : String.valueOf(settings.get("definition")),
					settings.get("rank") == null ? null : ((Number) settings.get("rank")).intValue())));
			return roles;
		}
		catch (IOException e) {
			throw new IllegalStateException("Cannot read " + file, e);
		}
	}

	private static List<Integer> issueNumbers() {
		String chosen = config.get("LIVE_TRIAGE_ISSUES");
		if (chosen != null) {
			return Arrays.stream(chosen.split(",")).map(String::strip).filter(text -> !text.isEmpty())
					.map(Integer::valueOf).toList();
		}
		List<Integer> latest = reader.listIssues(repo, IssueStateFilter.OPEN, null).stream().limit(5)
				.map(Issue::number).toList();
		assumeTrue(!latest.isEmpty(), "the repository has no open issues");
		return latest;
	}
}
