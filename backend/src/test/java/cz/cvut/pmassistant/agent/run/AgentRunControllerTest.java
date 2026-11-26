package cz.cvut.pmassistant.agent.run;

import static org.hamcrest.Matchers.containsString;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.ArgumentMatchers.anyInt;
import static org.mockito.ArgumentMatchers.anyLong;
import static org.mockito.Mockito.never;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.when;
import static org.springframework.security.test.web.servlet.request.SecurityMockMvcRequestPostProcessors.csrf;
import static org.springframework.security.test.web.servlet.request.SecurityMockMvcRequestPostProcessors.oauth2Login;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.get;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.post;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.jsonPath;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.status;

import java.time.Instant;
import java.util.List;
import java.util.Set;
import java.util.UUID;

import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.webmvc.test.autoconfigure.WebMvcTest;
import org.springframework.context.annotation.Import;
import org.springframework.http.MediaType;
import org.springframework.test.context.ActiveProfiles;
import org.springframework.test.context.bean.override.mockito.MockitoBean;
import org.springframework.test.web.servlet.MockMvc;
import org.springframework.test.web.servlet.ResultActions;
import org.springframework.test.web.servlet.request.RequestPostProcessor;

import cz.cvut.pmassistant.agent.quota.RunQuotaService.Decision;
import cz.cvut.pmassistant.agent.quota.RunQuotaService.Rejection;
import cz.cvut.pmassistant.github.http.GitHubApiException;
import cz.cvut.pmassistant.tenant.CurrentUser;
import cz.cvut.pmassistant.tenant.RepositoryNotFoundException;
import cz.cvut.pmassistant.tenant.WorkspaceAccessService;
import cz.cvut.pmassistant.tenant.WorkspaceNotFoundException;
import cz.cvut.pmassistant.tenant.WorkspaceRef;
import cz.cvut.pmassistant.tenant.labels.LabelsNotConfirmedException;
import cz.cvut.pmassistant.tenant.web.TenantWebConfig;

import tools.jackson.databind.json.JsonMapper;

/** Asking for a triage and following it: the answers for every way a request can go. */
@WebMvcTest(AgentRunController.class)
@Import(TenantWebConfig.class)
@ActiveProfiles("test")
class AgentRunControllerTest {

	private static final UUID APP_USER = UUID.fromString("00000000-0000-0000-0000-0000000000a1");
	private static final UUID WORKSPACE = UUID.fromString("00000000-0000-0000-0000-0000000000b1");
	private static final UUID RUN = UUID.fromString("00000000-0000-0000-0000-0000000000d1");
	private static final CurrentUser ADA = new CurrentUser(APP_USER, 5001, "ada");
	private static final String START = "/api/workspaces/{wid}/runs/triage";
	private static final String BODY = "{\"repoId\":4242,\"issueNumber\":12}";
	private static final WorkspaceRef REF = new WorkspaceRef(WORKSPACE, 11, Set.of(), null);

	@Autowired
	MockMvc mvc;
	@MockitoBean
	WorkspaceAccessService access;
	@MockitoBean
	AgentRunService runs;
	@MockitoBean
	AgentRunQueries queries;

	private static RequestPostProcessor ada() {
		return oauth2Login().attributes(attributes -> {
			attributes.put("id", 5001);
			attributes.put("login", "ada");
			attributes.put(CurrentUser.APP_USER_ID_ATTRIBUTE, APP_USER);
		});
	}

	@BeforeEach
	void adaOwnsTheWorkspace() {
		when(access.requireOwned(WORKSPACE, ADA)).thenReturn(REF);
	}

	private ResultActions start(String body) throws Exception {
		return mvc.perform(post(START, WORKSPACE).with(ada()).with(csrf()).contentType(MediaType.APPLICATION_JSON)
				.content(body));
	}

	@Test
	void anAcceptedRunAnswers202WithItsId() throws Exception {
		when(runs.startTriage(REF, ADA, 4242, 12)).thenReturn(new AgentRunService.Started(RUN, false));

		start(BODY).andExpect(status().isAccepted()).andExpect(jsonPath("$.runId").value(RUN.toString()))
				.andExpect(jsonPath("$.alreadyRunning").value(false));
	}

	@Test
	void aRunAlreadyInProgressIsAnsweredWithItsIdAndAFlag() throws Exception {
		when(runs.startTriage(REF, ADA, 4242, 12)).thenReturn(new AgentRunService.Started(RUN, true));

		start(BODY).andExpect(status().isAccepted()).andExpect(jsonPath("$.alreadyRunning").value(true));
	}

	@Test
	void aWorkspaceOfSomeoneElseIsNotFoundAndNothingIsStarted() throws Exception {
		when(access.requireOwned(WORKSPACE, ADA)).thenThrow(new WorkspaceNotFoundException(WORKSPACE));

		start(BODY).andExpect(status().isNotFound());

		verify(runs, never()).startTriage(any(), any(), anyLong(), anyInt());
	}

	@Test
	void aBodyWithoutAPositiveRepositoryAndIssueIsABadRequest() throws Exception {
		start("{}").andExpect(status().isBadRequest());
		start("{\"repoId\":4242,\"issueNumber\":0}").andExpect(status().isBadRequest());

		verify(runs, never()).startTriage(any(), any(), anyLong(), anyInt());
	}

	@Test
	void aRepositoryOfAnotherWorkspaceIsNotFound() throws Exception {
		when(runs.startTriage(REF, ADA, 4242, 12)).thenThrow(new RepositoryNotFoundException(4242L));

		start(BODY).andExpect(status().isNotFound());
	}

	@Test
	void unconfirmedLabelRolesAreAConflictThatSaysWhatToDo() throws Exception {
		when(runs.startTriage(REF, ADA, 4242, 12)).thenThrow(new LabelsNotConfirmedException("cvut-team/pm"));

		start(BODY).andExpect(status().isConflict()).andExpect(jsonPath("$.detail").value(
				containsString("confirm them first")));
	}

	@Test
	void aWorkspaceOverItsQuotaOrItsRunLimitIsToldToWaitWithTheReason() throws Exception {
		when(runs.startTriage(REF, ADA, 4242, 12)).thenThrow(new RunRejectedException(
				new Decision(Rejection.TOO_MANY_RUNS, "2 runs are already in progress (limit 2)")));

		start(BODY).andExpect(status().isTooManyRequests()).andExpect(jsonPath("$.reason").value("TOO_MANY_RUNS"))
				.andExpect(jsonPath("$.detail").value("2 runs are already in progress (limit 2)"));
	}

	@Test
	void aWorkspaceWhoseInstallationIsGoneIsAConflict() throws Exception {
		when(runs.startTriage(REF, ADA, 4242, 12)).thenThrow(new RunRejectedException(
				new Decision(Rejection.INSTALLATION_UNAVAILABLE, "The installation was removed")));

		start(BODY).andExpect(status().isConflict()).andExpect(jsonPath("$.reason").value("INSTALLATION_UNAVAILABLE"));
	}

	@Test
	void aMissingIssueIsNotFoundAndAPullRequestIsABadRequest() throws Exception {
		when(runs.startTriage(REF, ADA, 4242, 12)).thenThrow(new IssueNotTriageableException(
				IssueNotTriageableException.Reason.NOT_FOUND, "There is no issue #12"));
		when(runs.startTriage(REF, ADA, 4242, 13)).thenThrow(new IssueNotTriageableException(
				IssueNotTriageableException.Reason.PULL_REQUEST, "#13 is a pull request"));

		start(BODY).andExpect(status().isNotFound());
		start("{\"repoId\":4242,\"issueNumber\":13}").andExpect(status().isBadRequest());
	}

	@Test
	void aFullQueueIsServiceUnavailableAndAGitHubFailureIsABadGateway() throws Exception {
		when(runs.startTriage(REF, ADA, 4242, 12)).thenThrow(new RunQueueFullException());
		when(runs.startTriage(REF, ADA, 4242, 13)).thenThrow(
				new GitHubApiException("boom", "GET", "/repos/x/y/issues/13", 500, "r1", null));

		start(BODY).andExpect(status().isServiceUnavailable());
		start("{\"repoId\":4242,\"issueNumber\":13}").andExpect(status().isBadGateway());
	}

	@Test
	void aRunIsShownWithItsStepsAndItsResult() throws Exception {
		JsonMapper json = JsonMapper.builder().build();
		when(queries.get(REF, RUN)).thenReturn(new RunView(RUN, "triage", "COMPLETED", 4242L, 12, "gpt-test",
				Instant.parse("2026-11-25T10:00:00Z"), Instant.parse("2026-11-25T10:00:20Z"), 3, 900, 120, 0, 0,
				json.readTree("{\"category\":{\"value\":\"bug\"}}"), null,
				List.of(new RunView.StepView(1, "LLM", null, null, null, false, 300, 40, 1200),
						new RunView.StepView(2, "TOOL", "get_issue", json.readTree("{\"number\":12}"),
								json.readTree("\"issue text\""), false, null, null, 85))));

		mvc.perform(get("/api/workspaces/{wid}/runs/{id}", WORKSPACE, RUN).with(ada())).andExpect(status().isOk())
				.andExpect(jsonPath("$.status").value("COMPLETED")).andExpect(jsonPath("$.issueNumber").value(12))
				.andExpect(jsonPath("$.result.category.value").value("bug"))
				.andExpect(jsonPath("$.failure").doesNotExist())
				.andExpect(jsonPath("$.steps.length()").value(2))
				.andExpect(jsonPath("$.steps[1].tool").value("get_issue"))
				.andExpect(jsonPath("$.inputTokens").value(900));
	}

	@Test
	void aFailedRunShowsWhyItFailed() throws Exception {
		when(queries.get(REF, RUN)).thenReturn(new RunView(RUN, "triage", "FAILED", 4242L, 12, "gpt-test",
				Instant.parse("2026-11-25T10:00:00Z"), Instant.parse("2026-11-25T10:00:20Z"), 2, 500, 60, 0, 0, null,
				new RunView.Failure("INVALID_FINAL_ANSWER", "The final answer was invalid twice"), List.of()));

		mvc.perform(get("/api/workspaces/{wid}/runs/{id}", WORKSPACE, RUN).with(ada())).andExpect(status().isOk())
				.andExpect(jsonPath("$.failure.reason").value("INVALID_FINAL_ANSWER"))
				.andExpect(jsonPath("$.result").doesNotExist());
	}

	@Test
	void aRunOfAnotherWorkspaceAndAnUnknownRunAreBothNotFound() throws Exception {
		when(queries.get(REF, RUN)).thenThrow(new AgentRunQueries.RunNotFoundException(RUN));

		mvc.perform(get("/api/workspaces/{wid}/runs/{id}", WORKSPACE, RUN).with(ada()))
				.andExpect(status().isNotFound());
	}
}
