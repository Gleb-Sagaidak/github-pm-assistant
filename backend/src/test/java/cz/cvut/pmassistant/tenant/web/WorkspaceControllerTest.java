package cz.cvut.pmassistant.tenant.web;

import static org.mockito.ArgumentMatchers.any;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.when;
import static org.springframework.security.test.web.servlet.request.SecurityMockMvcRequestPostProcessors.csrf;
import static org.springframework.security.test.web.servlet.request.SecurityMockMvcRequestPostProcessors.oauth2Login;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.get;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.post;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.header;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.jsonPath;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.status;

import java.time.Instant;
import java.util.List;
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
import org.springframework.test.web.servlet.request.RequestPostProcessor;

import cz.cvut.pmassistant.github.GitHubUserClient;
import cz.cvut.pmassistant.tenant.CurrentUser;
import cz.cvut.pmassistant.tenant.UserGitHubAccess;
import cz.cvut.pmassistant.tenant.WorkspaceAccessService;
import cz.cvut.pmassistant.tenant.WorkspaceNotFoundException;
import cz.cvut.pmassistant.tenant.WorkspaceRejectedException;
import cz.cvut.pmassistant.tenant.WorkspaceRejectedException.Reason;
import cz.cvut.pmassistant.tenant.WorkspaceService;
import cz.cvut.pmassistant.tenant.WorkspaceService.CreateWorkspace;
import cz.cvut.pmassistant.tenant.WorkspaceView;

/** The workspace endpoints: what the screens send, what they get back, and the refusals. */
@WebMvcTest(WorkspaceController.class)
@Import(TenantWebConfig.class)
@ActiveProfiles("test")
class WorkspaceControllerTest {

	private static final UUID APP_USER = UUID.fromString("00000000-0000-0000-0000-0000000000a1");
	private static final UUID WORKSPACE = UUID.fromString("00000000-0000-0000-0000-0000000000b1");
	private static final CurrentUser ADA = new CurrentUser(APP_USER, 5001, "ada");
	private static final WorkspaceView VIEW = new WorkspaceView(WORKSPACE, "Team A", 11, "cvut-team", true, null,
			List.of(new WorkspaceView.RepositoryView(4242, "cvut-team", "pm", false)), Instant.EPOCH);
	private static final String BODY = """
			{"name": "Team A", "installationId": 11, "repoIds": [4242]}""";

	@Autowired
	MockMvc mvc;
	@MockitoBean
	WorkspaceService workspaces;
	@MockitoBean
	WorkspaceAccessService access;
	@MockitoBean
	UserGitHubAccess userGitHub;

	private final GitHubUserClient github = mock(GitHubUserClient.class);

	@BeforeEach
	void adaHasAToken() {
		when(userGitHub.clientFor(any())).thenReturn(github);
	}

	private static RequestPostProcessor ada() {
		return oauth2Login().attributes(attributes -> {
			attributes.put("id", 5001);
			attributes.put("login", "ada");
			attributes.put(CurrentUser.APP_USER_ID_ATTRIBUTE, APP_USER);
		});
	}

	@Test
	void aWorkspaceIsCreatedFromTheChoicesOfTheUser() throws Exception {
		when(workspaces.create(ADA, github, new CreateWorkspace("Team A", 11, List.of(4242L), null)))
				.thenReturn(VIEW);

		mvc.perform(post("/api/workspaces").with(ada()).with(csrf()).contentType(MediaType.APPLICATION_JSON)
				.content(BODY)).andExpect(status().isCreated())
				.andExpect(header().string("Location", "/api/workspaces/" + WORKSPACE))
				.andExpect(jsonPath("$.name").value("Team A"))
				.andExpect(jsonPath("$.repositories[0].name").value("pm"));
	}

	@Test
	void aRequestWithoutANameOrRepositoriesIsBad() throws Exception {
		mvc.perform(post("/api/workspaces").with(ada()).with(csrf()).contentType(MediaType.APPLICATION_JSON)
				.content("""
						{"name": " ", "installationId": 11, "repoIds": [4242]}""")).andExpect(status().isBadRequest());
		mvc.perform(post("/api/workspaces").with(ada()).with(csrf()).contentType(MediaType.APPLICATION_JSON)
				.content("""
						{"name": "Team A", "installationId": 11, "repoIds": []}""")).andExpect(status().isBadRequest());
	}

	@Test
	void aRefusalShowsItsReason() throws Exception {
		when(workspaces.create(any(), any(), any())).thenThrow(
				new WorkspaceRejectedException(Reason.REPOSITORY_TAKEN, "A repository is already in a workspace"));

		mvc.perform(post("/api/workspaces").with(ada()).with(csrf()).contentType(MediaType.APPLICATION_JSON)
				.content(BODY)).andExpect(status().isConflict()).andExpect(jsonPath("$.reason").value("REPOSITORY_TAKEN"));
	}

	@Test
	void creatingWithoutTheCsrfTokenIsForbidden() throws Exception {
		mvc.perform(post("/api/workspaces").with(ada()).contentType(MediaType.APPLICATION_JSON).content(BODY))
				.andExpect(status().isForbidden());
	}

	@Test
	void theListHoldsTheWorkspacesOfTheSignedInUser() throws Exception {
		when(workspaces.listOwnedBy(APP_USER)).thenReturn(List.of(VIEW));

		mvc.perform(get("/api/workspaces").with(ada())).andExpect(status().isOk())
				.andExpect(jsonPath("$[0].id").value(WORKSPACE.toString()));
	}

	@Test
	void aWorkspaceOfSomeoneElseIsNotFound() throws Exception {
		when(access.requireOwned(WORKSPACE, ADA)).thenThrow(new WorkspaceNotFoundException(WORKSPACE));

		mvc.perform(get("/api/workspaces/{wid}", WORKSPACE).with(ada())).andExpect(status().isNotFound());
	}

	@Test
	void theOwnerOpensTheirWorkspaceAfterTheAccessCheck() throws Exception {
		when(workspaces.get(WORKSPACE, APP_USER)).thenReturn(VIEW);

		mvc.perform(get("/api/workspaces/{wid}", WORKSPACE).with(ada())).andExpect(status().isOk())
				.andExpect(jsonPath("$.accountLogin").value("cvut-team"));

		verify(access).requireOwned(WORKSPACE, ADA);
	}
}
