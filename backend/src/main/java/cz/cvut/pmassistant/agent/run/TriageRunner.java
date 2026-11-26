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
import cz.cvut.pmassistant.agent.FailureReason;
import cz.cvut.pmassistant.agent.RunContext;
import cz.cvut.pmassistant.agent.triage.TriageAgentFactory;
import cz.cvut.pmassistant.agent.triage.TriagePromptBuilder;
import cz.cvut.pmassistant.agent.triage.TriageTarget;
import cz.cvut.pmassistant.llm.model.Usage;
import cz.cvut.pmassistant.tenant.WorkspaceRef;
import cz.cvut.pmassistant.tenant.labels.LabelSnapshot;

import tools.jackson.databind.JsonNode;

/**
 * The part of a triage run that happens on a worker thread: build the agent for the repository's labels and run
 * the loop. The run was queued by {@link AgentRunService}; the loop moves it to running and records everything.
 */
@Component
public class TriageRunner {

	private static final Logger log = LoggerFactory.getLogger(TriageRunner.class);

	private final TriageAgentFactory agents;
	private final AgentLoop loop;
	private final AgentRunRecorder recorder;
	private final Clock clock;

	TriageRunner(TriageAgentFactory agents, AgentLoop loop, AgentRunRecorder recorder, Clock clock) {
		this.agents = agents;
		this.loop = loop;
		this.recorder = recorder;
		this.clock = clock;
	}

	/** Never throws: a worker thread has nobody to tell, so every failure ends up in the run's record. */
	public void run(WorkspaceRef workspace, TriageTarget target, LabelSnapshot labels, RunContext context,
			UUID triggeredBy, JsonNode input) {
		AgentDefinition agent;
		try {
			agent = agents.create(workspace, target, labels);
		}
		catch (RuntimeException e) {
			// The loop never started, so it cannot record the failure: do it here, or the run would stay queued.
			log.error("Could not set up the triage of {}#{}", target.repo().fullName(), target.issueNumber(), e);
			recorder.finished(context.runId(), new AgentRunRecorder.RunFinish(workspace.workspaceId(), clock.instant(),
					new AgentRunResult.Failed(FailureReason.INTERNAL_ERROR, String.valueOf(e)), 0, Usage.ZERO, 0));
			return;
		}
		AgentRunRequest request = new AgentRunRequest(agent,
				TriagePromptBuilder.firstMessage(target, LocalDate.now(clock)), "MANUAL", triggeredBy,
				target.repo().githubRepoId(), input);
		try {
			loop.run(request, context);
		}
		catch (RuntimeException e) {
			// The loop has recorded the run as failed before rethrowing; only the log is left to do.
			log.error("The triage run {} failed unexpectedly", context.runId(), e);
		}
	}
}
