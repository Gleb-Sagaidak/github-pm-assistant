package cz.cvut.pmassistant.proposal;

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

/** Proposals over HTTP: what a list and a page of details look like, and that a foreign workspace is not found. */
@WebMvcTest(ProposalController.class)
@Import(TenantWebConfig.class)
@ActiveProfiles("test")
class ProposalControllerTest {

	private static final UUID APP_USER = UUID.fromString("00000000-0000-0000-0000-0000000000a1");
	private static final UUID WORKSPACE = UUID.fromString("00000000-0000-0000-0000-0000000000b1");
	private static final UUID PROPOSAL = UUID.fromString("00000000-0000-0000-0000-0000000000e1");
	private static final UUID RUN = UUID.fromString("00000000-0000-0000-0000-0000000000d1");
	private static final CurrentUser ADA = new CurrentUser(APP_USER, 5001, "ada");
	private static final WorkspaceRef REF = new WorkspaceRef(WORKSPACE, 11, Set.of(), null);
	private static final Instant AT = Instant.parse("2026-11-28T10:00:00Z");

	@Autowired
	MockMvc mvc;
	@MockitoBean
	WorkspaceAccessService access;
	@MockitoBean
	ProposalQueries queries;
	@MockitoBean
	ProposalDecisionService decisions;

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
		when(queries.list(REF, ProposalStatus.PENDING, 1)).thenReturn(new ProposalQueries.Page(1, false,
				List.of(new ProposalQueries.Summary(PROPOSAL, "PENDING", 4242L, 12, "Crash", "triage", AT, null))));

		mvc.perform(get("/api/workspaces/{wid}/proposals", WORKSPACE).with(ada()).param("status", "PENDING")
				.param("page", "1")).andExpect(status().isOk()).andExpect(jsonPath("$.page").value(1))
				.andExpect(jsonPath("$.proposals[0].title").value("Crash"))
				.andExpect(jsonPath("$.proposals[0].status").value("PENDING"));
	}

	@Test
	void aStatusThatDoesNotExistIsABadRequest() throws Exception {
		mvc.perform(get("/api/workspaces/{wid}/proposals", WORKSPACE).with(ada()).param("status", "NOPE"))
				.andExpect(status().isBadRequest());

		verify(queries, never()).list(any(), any(), anyInt());
	}

	@Test
	void aProposalIsShownWithItsActionsAndTheCurrentIssue() throws Exception {
		JsonMapper json = JsonMapper.shared();
		when(queries.get(REF, PROPOSAL)).thenReturn(new ProposalQueries.Detail(PROPOSAL, "PENDING", 4242L, 12, RUN,
				"triage", AT, null, null, json.readTree("{\"title\":\"Crash\"}"), json.readTree("{}"),
				List.of(new ProposalQueries.ActionView(UUID.randomUUID(), 1, "ADD_LABEL",
						json.readTree("{\"value\":\"bug\"}"), "It crashes", null)),
				null, null));

		mvc.perform(get("/api/workspaces/{wid}/proposals/{id}", WORKSPACE, PROPOSAL).with(ada()))
				.andExpect(status().isOk()).andExpect(jsonPath("$.runId").value(RUN.toString()))
				.andExpect(jsonPath("$.snapshot.title").value("Crash"))
				.andExpect(jsonPath("$.actions[0].type").value("ADD_LABEL"))
				.andExpect(jsonPath("$.actions[0].params.value").value("bug"))
				.andExpect(jsonPath("$.decision").doesNotExist());
	}

	@Test
	void anApprovalIsAcceptedWithTheCommentAndTheSignedInUser() throws Exception {
		mvc.perform(post("/api/workspaces/{wid}/proposals/{id}/approve", WORKSPACE, PROPOSAL).with(ada()).with(csrf())
				.contentType(MediaType.APPLICATION_JSON).content("{\"comment\":\"looks right\"}"))
				.andExpect(status().isAccepted()).andExpect(jsonPath("$.id").value(PROPOSAL.toString()))
				.andExpect(jsonPath("$.status").value("APPROVED"));

		verify(decisions).approve(REF, ADA, PROPOSAL, "looks right");
	}

	@Test
	void aRejectionNeedsNoBodyAndAnswers200() throws Exception {
		mvc.perform(post("/api/workspaces/{wid}/proposals/{id}/reject", WORKSPACE, PROPOSAL).with(ada()).with(csrf()))
				.andExpect(status().isOk()).andExpect(jsonPath("$.status").value("REJECTED"));

		verify(decisions).reject(REF, ADA, PROPOSAL, null);
	}

	@Test
	void aCommentThatIsTooLongIsABadRequestAndNothingIsDecided() throws Exception {
		mvc.perform(post("/api/workspaces/{wid}/proposals/{id}/approve", WORKSPACE, PROPOSAL).with(ada()).with(csrf())
				.contentType(MediaType.APPLICATION_JSON).content("{\"comment\":\"" + "x".repeat(2001) + "\"}"))
				.andExpect(status().isBadRequest());

		verify(decisions, never()).approve(any(), any(), any(), any());
	}

	@Test
	void aRefusalOfTheServiceIsAnsweredWithItsStatus() throws Exception {
		doThrow(new ApiException(HttpStatus.CONFLICT, "The proposal is APPROVED")).when(decisions).approve(REF, ADA,
				PROPOSAL, null);

		mvc.perform(post("/api/workspaces/{wid}/proposals/{id}/approve", WORKSPACE, PROPOSAL).with(ada()).with(csrf()))
				.andExpect(status().isConflict());
	}

	@Test
	void aWorkspaceOfSomeoneElseIsNotFoundAndNothingIsRead() throws Exception {
		when(access.requireOwned(WORKSPACE, ADA)).thenThrow(ApiException.notFound("Workspace of bob"));

		mvc.perform(get("/api/workspaces/{wid}/proposals", WORKSPACE).with(ada())).andExpect(status().isNotFound());
		mvc.perform(get("/api/workspaces/{wid}/proposals/{id}", WORKSPACE, PROPOSAL).with(ada()))
				.andExpect(status().isNotFound());

		mvc.perform(post("/api/workspaces/{wid}/proposals/{id}/approve", WORKSPACE, PROPOSAL).with(ada()).with(csrf()))
				.andExpect(status().isNotFound());

		verify(queries, never()).get(any(), any());
		verify(decisions, never()).approve(any(), any(), any(), any());
	}
}
