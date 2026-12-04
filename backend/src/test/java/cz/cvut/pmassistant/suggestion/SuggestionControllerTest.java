package cz.cvut.pmassistant.suggestion;

import static org.mockito.ArgumentMatchers.any;
import static org.mockito.ArgumentMatchers.anyInt;
import static org.mockito.Mockito.doThrow;
import static org.mockito.Mockito.never;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.when;
import static org.springframework.security.test.web.servlet.request.SecurityMockMvcRequestPostProcessors.oauth2Login;
import static org.springframework.security.test.web.servlet.request.SecurityMockMvcRequestPostProcessors.csrf;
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
import org.springframework.http.HttpStatus;
import org.springframework.http.MediaType;
import org.springframework.test.context.ActiveProfiles;
import org.springframework.test.context.bean.override.mockito.MockitoBean;
import org.springframework.test.web.servlet.MockMvc;
import org.springframework.test.web.servlet.request.RequestPostProcessor;

import cz.cvut.pmassistant.api.ApiException;
import cz.cvut.pmassistant.tenant.CurrentUser;
import cz.cvut.pmassistant.tenant.WorkspaceAccessService;
import cz.cvut.pmassistant.tenant.WorkspaceRef;
import cz.cvut.pmassistant.tenant.web.TenantWebConfig;

import tools.jackson.databind.json.JsonMapper;

/** Suggestions over HTTP: what a list and a page of details look like, and that a foreign workspace is not found. */
@WebMvcTest(SuggestionController.class)
@Import(TenantWebConfig.class)
@ActiveProfiles("test")
class SuggestionControllerTest {

	private static final UUID APP_USER = UUID.fromString("00000000-0000-0000-0000-0000000000a1");
	private static final UUID WORKSPACE = UUID.fromString("00000000-0000-0000-0000-0000000000b1");
	private static final UUID SUGGESTION = UUID.fromString("00000000-0000-0000-0000-0000000000e1");
	private static final UUID RUN = UUID.fromString("00000000-0000-0000-0000-0000000000d1");
	private static final CurrentUser ADA = new CurrentUser(APP_USER, 5001, "ada");
	private static final WorkspaceRef REF = new WorkspaceRef(WORKSPACE, 11, Set.of(), null);
	private static final Instant AT = Instant.parse("2026-11-28T10:00:00Z");

	@Autowired
	MockMvc mvc;
	@MockitoBean
	WorkspaceAccessService access;
	@MockitoBean
	SuggestionQueries queries;
	@MockitoBean
	SuggestionDecisionService decisions;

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

	@Test
	void theListCanBeNarrowedByStatus() throws Exception {
		when(queries.list(REF, SuggestionStatus.PENDING, 1)).thenReturn(new SuggestionQueries.Page(1, false,
				List.of(new SuggestionQueries.Summary(SUGGESTION, "PENDING", 4242L, 12, "Crash", "triage", AT, null, List.of()))));

		mvc.perform(get("/api/workspaces/{wid}/suggestions", WORKSPACE).with(ada()).param("status", "PENDING")
				.param("page", "1")).andExpect(status().isOk()).andExpect(jsonPath("$.page").value(1))
				.andExpect(jsonPath("$.suggestions[0].title").value("Crash"))
				.andExpect(jsonPath("$.suggestions[0].status").value("PENDING"));
	}

	@Test
	void aStatusThatDoesNotExistIsABadRequest() throws Exception {
		mvc.perform(get("/api/workspaces/{wid}/suggestions", WORKSPACE).with(ada()).param("status", "NOPE"))
				.andExpect(status().isBadRequest());

		verify(queries, never()).list(any(), any(), anyInt());
	}

	@Test
	void aSuggestionIsShownWithItsActionsAndTheCurrentIssue() throws Exception {
		JsonMapper json = JsonMapper.shared();
		when(queries.get(REF, SUGGESTION)).thenReturn(new SuggestionQueries.Detail(SUGGESTION, "PENDING", 4242L, 12, RUN,
				"triage", AT, null, null, json.readTree("{\"title\":\"Crash\"}"), json.readTree("{}"),
				List.of(new SuggestionQueries.ActionView(UUID.randomUUID(), 1, "ADD_LABEL",
						json.readTree("{\"value\":\"bug\"}"), "It crashes", null)),
				null, null));

		mvc.perform(get("/api/workspaces/{wid}/suggestions/{id}", WORKSPACE, SUGGESTION).with(ada()))
				.andExpect(status().isOk()).andExpect(jsonPath("$.runId").value(RUN.toString()))
				.andExpect(jsonPath("$.snapshot.title").value("Crash"))
				.andExpect(jsonPath("$.actions[0].type").value("ADD_LABEL"))
				.andExpect(jsonPath("$.actions[0].params.value").value("bug"))
				.andExpect(jsonPath("$.decision").doesNotExist());
	}

	@Test
	void anApprovalIsAcceptedWithTheCommentAndTheSignedInUser() throws Exception {
		mvc.perform(post("/api/workspaces/{wid}/suggestions/{id}/approve", WORKSPACE, SUGGESTION).with(ada()).with(csrf())
				.contentType(MediaType.APPLICATION_JSON).content("{\"comment\":\"looks right\"}"))
				.andExpect(status().isAccepted()).andExpect(jsonPath("$.id").value(SUGGESTION.toString()))
				.andExpect(jsonPath("$.status").value("APPROVED"));

		verify(decisions).approve(REF, ADA, SUGGESTION, "looks right");
	}

	@Test
	void aRejectionNeedsNoBodyAndAnswers200() throws Exception {
		mvc.perform(post("/api/workspaces/{wid}/suggestions/{id}/reject", WORKSPACE, SUGGESTION).with(ada()).with(csrf()))
				.andExpect(status().isOk()).andExpect(jsonPath("$.status").value("REJECTED"));

		verify(decisions).reject(REF, ADA, SUGGESTION, null);
	}

	@Test
	void aCommentThatIsTooLongIsABadRequestAndNothingIsDecided() throws Exception {
		mvc.perform(post("/api/workspaces/{wid}/suggestions/{id}/approve", WORKSPACE, SUGGESTION).with(ada()).with(csrf())
				.contentType(MediaType.APPLICATION_JSON).content("{\"comment\":\"" + "x".repeat(2001) + "\"}"))
				.andExpect(status().isBadRequest());

		verify(decisions, never()).approve(any(), any(), any(), any());
	}

	@Test
	void aRefusalOfTheServiceIsAnsweredWithItsStatus() throws Exception {
		doThrow(new ApiException(HttpStatus.CONFLICT, "The suggestion is APPROVED")).when(decisions).approve(REF, ADA,
				SUGGESTION, null);

		mvc.perform(post("/api/workspaces/{wid}/suggestions/{id}/approve", WORKSPACE, SUGGESTION).with(ada()).with(csrf()))
				.andExpect(status().isConflict());
	}

	@Test
	void aWorkspaceOfSomeoneElseIsNotFoundAndNothingIsRead() throws Exception {
		when(access.requireOwned(WORKSPACE, ADA)).thenThrow(ApiException.notFound("Workspace of bob"));

		mvc.perform(get("/api/workspaces/{wid}/suggestions", WORKSPACE).with(ada())).andExpect(status().isNotFound());
		mvc.perform(get("/api/workspaces/{wid}/suggestions/{id}", WORKSPACE, SUGGESTION).with(ada()))
				.andExpect(status().isNotFound());

		mvc.perform(post("/api/workspaces/{wid}/suggestions/{id}/approve", WORKSPACE, SUGGESTION).with(ada()).with(csrf()))
				.andExpect(status().isNotFound());

		verify(queries, never()).get(any(), any());
		verify(decisions, never()).approve(any(), any(), any(), any());
	}
}
