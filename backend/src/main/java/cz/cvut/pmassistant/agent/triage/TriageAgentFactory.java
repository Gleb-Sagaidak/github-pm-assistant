package cz.cvut.pmassistant.agent.triage;

import java.util.List;
import java.util.Locale;
import java.util.Set;
import java.util.stream.Collectors;

import org.springframework.context.annotation.Lazy;
import org.springframework.stereotype.Component;

import cz.cvut.pmassistant.agent.AgentDefinition;
import cz.cvut.pmassistant.agent.FinalAnswerCheck;
import cz.cvut.pmassistant.agent.RunLimits;
import cz.cvut.pmassistant.agent.Tool;
import cz.cvut.pmassistant.agent.triage.tools.GetAssigneeCandidatesTool;
import cz.cvut.pmassistant.agent.triage.tools.GetIssueHistoryTool;
import cz.cvut.pmassistant.agent.triage.tools.GetIssueTool;
import cz.cvut.pmassistant.agent.triage.tools.IssueCorpus;
import cz.cvut.pmassistant.agent.triage.tools.ListLabelsTool;
import cz.cvut.pmassistant.agent.triage.tools.SearchSimilarIssuesTool;
import cz.cvut.pmassistant.config.AppProperties;
import cz.cvut.pmassistant.github.CachingGitHubReader;
import cz.cvut.pmassistant.github.GitHubClients;
import cz.cvut.pmassistant.github.GitHubReader;
import cz.cvut.pmassistant.github.model.User;
import cz.cvut.pmassistant.tenant.WorkspaceRef;
import cz.cvut.pmassistant.tenant.labels.LabelSnapshot;

/**
 * Puts the triage agent together for one run. It is built per run, not once, because its prompt, its result
 * schema and its tools depend on the labels of the repository (NFR11) and on the issue; the same labels always
 * give the same prompt and schema, so nothing is lost for prompt caching.
 * <p>
 * The tools get only a {@link GitHubReader}: this agent cannot write to GitHub, its single way to act is the
 * terminal tool, and even that only produces a proposal.
 */
@Component
public class TriageAgentFactory {

	public static final String AGENT_NAME = "triage";

	private final GitHubClients clients;
	private final RunLimits limits;

	TriageAgentFactory(@Lazy GitHubClients clients, AppProperties properties) {
		this.clients = clients;
		this.limits = properties.triage().limits().toRunLimits();
	}

	/** The agent for an issue of a workspace, reading with the token of the workspace's installation. */
	public AgentDefinition create(WorkspaceRef workspace, TriageTarget target, LabelSnapshot labels) {
		return create(clients.readerFor(workspace.installationId()), target, labels, limits);
	}

	public static AgentDefinition create(GitHubReader reader, TriageTarget target, LabelSnapshot labels,
			RunLimits limits) {
		List<Tool> tools = List.of(new GetIssueTool(reader, target), new SearchSimilarIssuesTool(reader, target),
				new GetIssueHistoryTool(reader, target), new ListLabelsTool(labels),
				new GetAssigneeCandidatesTool(reader, target));
		return new AgentDefinition(AGENT_NAME, TriagePromptBuilder.systemPrompt(labels), tools,
				TriageSchemaFactory.terminalTool(labels), limits, check(reader, target, labels));
	}

	/**
	 * The domain check of the final answer. The data it needs comes from the run's cache, so after the tools have
	 * looked at the collaborators and the issues it asks GitHub for nothing.
	 */
	private static FinalAnswerCheck check(GitHubReader reader, TriageTarget target, LabelSnapshot labels) {
		return (finalArguments, context) -> new TriageResultValidator(target.issueNumber(), labels,
				() -> collaborators(new CachingGitHubReader(reader, context.cache()), target),
				() -> IssueCorpus.of(reader, target.repo(), context).numbers())
				.problems(TriageResult.parse(finalArguments));
	}

	private static Set<String> collaborators(GitHubReader reader, TriageTarget target) {
		return reader.listCollaborators(target.repo()).stream().map(User::login)
				.map(login -> login.toLowerCase(Locale.ROOT)).collect(Collectors.toSet());
	}
}
