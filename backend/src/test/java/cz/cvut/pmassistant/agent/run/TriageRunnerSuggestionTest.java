package cz.cvut.pmassistant.agent.run;

import static cz.cvut.pmassistant.agent.triage.TriageTestSupport.REPO;
import static cz.cvut.pmassistant.agent.triage.TriageTestSupport.TARGET;
import static cz.cvut.pmassistant.agent.triage.TriageTestSupport.WORKSPACE_ID;
import static cz.cvut.pmassistant.agent.triage.TriageTestSupport.context;
import static cz.cvut.pmassistant.agent.triage.TriageTestSupport.issue;
import static cz.cvut.pmassistant.agent.triage.TriageTestSupport.json;
import static cz.cvut.pmassistant.agent.triage.TriageTestSupport.wordLabels;
import static cz.cvut.pmassistant.agent.triage.TriageTestSupport.workspace;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.ArgumentMatchers.anyInt;
import static org.mockito.ArgumentMatchers.anyLong;
import static org.mockito.ArgumentMatchers.eq;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.never;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.when;

import java.time.Clock;
import java.time.Instant;
import java.time.ZoneOffset;
import java.util.List;
import java.util.UUID;

import org.junit.jupiter.api.Test;

import cz.cvut.pmassistant.agent.AgentDefinition;
import cz.cvut.pmassistant.agent.AgentLoop;
import cz.cvut.pmassistant.agent.AgentRunRecorder;
import cz.cvut.pmassistant.agent.AgentRunRequest;
import cz.cvut.pmassistant.agent.AgentRunResult;
import cz.cvut.pmassistant.agent.FailureReason;
import cz.cvut.pmassistant.agent.RunContext;
import cz.cvut.pmassistant.agent.triage.IssueSnapshot;
import cz.cvut.pmassistant.agent.triage.TriageAgentFactory;
import cz.cvut.pmassistant.agent.triage.TriageResult;
import cz.cvut.pmassistant.suggestion.SuggestionService;
import cz.cvut.pmassistant.tenant.WorkspaceRef;
import cz.cvut.pmassistant.tenant.labels.LabelSnapshot;

/** A triage run that completes becomes a suggestion; one that does not, or a suggestion that fails, changes nothing. */
class TriageRunnerSuggestionTest {

	private static final String ANSWER = """
			{"issue_number":12,"category":{"value":"bug","justification":"It crashes"},"labels":[],
			 "priority":null,"assignee":{"value":null,"justification":"Nobody fits"},"evidence_issue_numbers":[]}""";

	private final TriageAgentFactory agents = mock(TriageAgentFactory.class);
	private final AgentLoop loop = mock(AgentLoop.class);
	private final AgentRunRecorder recorder = mock(AgentRunRecorder.class);
	private final SuggestionService suggestions = mock(SuggestionService.class);
	private final TriageRunner runner = new TriageRunner(agents, loop, recorder, suggestions,
			Clock.fixed(Instant.parse("2026-11-28T10:00:00Z"), ZoneOffset.UTC));

	private final WorkspaceRef workspace = workspace();
	private final LabelSnapshot labels = wordLabels();
	private final IssueSnapshot snapshot = IssueSnapshot.from(issue(12, "Crash", "Body", List.of(), List.of(), 0));
	private final RunContext context = context();

	private void run(AgentRunResult result) {
		when(agents.create(workspace, TARGET, labels)).thenReturn(mock(AgentDefinition.class));
		when(loop.run(any(AgentRunRequest.class), eq(context))).thenReturn(result);
		runner.run(workspace, TARGET, snapshot, labels, context, UUID.randomUUID(), json("{}"));
	}

	@Test
	void aCompletedRunIsHandedToTheSuggestionServiceWithTheSnapshotItStartedFrom() {
		run(new AgentRunResult.Completed(json(ANSWER)));

		verify(suggestions).suggest(eq(WORKSPACE_ID), eq("triage"), eq(REPO.githubRepoId()), eq(12), eq(context.runId()),
				eq(snapshot), eq(labels), any(TriageResult.class));
	}

	@Test
	void aFailedRunMakesNoSuggestion() {
		run(new AgentRunResult.Failed(FailureReason.INVALID_FINAL_ANSWER, "twice"));

		verify(suggestions, never()).suggest(any(), any(), anyLong(), anyInt(), any(), any(), any(), any());
	}

	@Test
	void aSuggestionThatCannotBeStoredIsLoggedAndTheRunKeepsItsOutcome() {
		when(suggestions.suggest(any(), any(), anyLong(), anyInt(), any(), any(), any(), any()))
				.thenThrow(new IllegalStateException("database is gone"));

		run(new AgentRunResult.Completed(json(ANSWER)));

		verify(recorder, never()).finished(any(), any());
	}
}
