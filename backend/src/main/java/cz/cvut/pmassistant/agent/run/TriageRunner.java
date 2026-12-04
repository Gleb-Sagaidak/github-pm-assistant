package cz.cvut.pmassistant.agent.run;

import java.time.Clock;
import java.time.LocalDate;
import java.util.UUID;

import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.stereotype.Component;

import cz.cvut.pmassistant.agent.AgentDefinition;
import cz.cvut.pmassistant.agent.AgentLoop;
import cz.cvut.pmassistant.agent.AgentRunRecorder;
import cz.cvut.pmassistant.agent.AgentRunRequest;
import cz.cvut.pmassistant.agent.AgentRunResult;
import cz.cvut.pmassistant.agent.RunContext;
import cz.cvut.pmassistant.agent.triage.IssueSnapshot;
import cz.cvut.pmassistant.agent.triage.TriageAgentFactory;
import cz.cvut.pmassistant.agent.triage.TriagePromptBuilder;
import cz.cvut.pmassistant.agent.triage.TriageResult;
import cz.cvut.pmassistant.agent.triage.TriageTarget;
import cz.cvut.pmassistant.suggestion.SuggestionService;
import cz.cvut.pmassistant.tenant.WorkspaceRef;
import cz.cvut.pmassistant.tenant.labels.LabelSnapshot;

import tools.jackson.databind.JsonNode;

/**
 * The part of a triage run that happens on a worker thread: build the agent for the repository's labels and run
 * the loop. The run was queued by {@link AgentRunService}; the loop moves it to running and records everything.
 * A run that completes becomes a suggestion.
 */
@Component
public class TriageRunner {

	private static final Logger log = LoggerFactory.getLogger(TriageRunner.class);

	private final TriageAgentFactory agents;
	private final AgentLoop loop;
	private final AgentRunRecorder recorder;
	private final SuggestionService suggestions;
	private final Clock clock;

	TriageRunner(TriageAgentFactory agents, AgentLoop loop, AgentRunRecorder recorder, SuggestionService suggestions,
			Clock clock) {
		this.agents = agents;
		this.loop = loop;
		this.recorder = recorder;
		this.suggestions = suggestions;
		this.clock = clock;
	}

	/**
	 * Never throws: a worker thread has nobody to tell, so every failure ends up in the run's record.
	 *
	 * @param snapshot the issue as it was before the run; the suggestion is planned and judged against it
	 */
	public void run(WorkspaceRef workspace, TriageTarget target, IssueSnapshot snapshot, LabelSnapshot labels,
			RunContext context, UUID triggeredBy, JsonNode input) {
		AgentDefinition agent;
		try {
			agent = agents.create(workspace, target, labels);
		}
		catch (RuntimeException e) {
			// The loop never started, so it cannot record the failure: do it here, or the run would stay queued.
			log.error("Could not set up the triage of {}#{}", target.repo().fullName(), target.issueNumber(), e);
			recorder.finished(context.runId(),
					AgentRunRecorder.RunFinish.failedBeforeStart(workspace.workspaceId(), clock.instant(), String.valueOf(e)));
			return;
		}
		AgentRunRequest request = new AgentRunRequest(agent,
				TriagePromptBuilder.firstMessage(target, LocalDate.now(clock)), "MANUAL", triggeredBy,
				target.repo().githubRepoId(), input);
		AgentRunResult result;
		try {
			result = loop.run(request, context);
		}
		catch (RuntimeException e) {
			// The loop has recorded the run as failed before rethrowing; only the log is left to do.
			log.error("The triage run {} failed unexpectedly", context.runId(), e);
			return;
		}
		if (result instanceof AgentRunResult.Completed completed) {
			suggest(workspace, target, snapshot, labels, context, completed);
		}
	}

	/**
	 * The run is over and recorded as completed; what comes of it is a suggestion for a person to decide on. A
	 * failure here is logged and leaves the run as it is: there is no suggestion to find, and the run says why.
	 */
	private void suggest(WorkspaceRef workspace, TriageTarget target, IssueSnapshot snapshot, LabelSnapshot labels,
			RunContext context, AgentRunResult.Completed completed) {
		try {
			suggestions.suggest(workspace.workspaceId(), TriageAgentFactory.AGENT_NAME, target.repo().githubRepoId(),
					target.issueNumber(), context.runId(), snapshot, labels, TriageResult.parse(completed.finalArguments()));
		}
		catch (RuntimeException e) {
			log.error("Could not make a suggestion from the triage run {}", context.runId(), e);
		}
	}
}
