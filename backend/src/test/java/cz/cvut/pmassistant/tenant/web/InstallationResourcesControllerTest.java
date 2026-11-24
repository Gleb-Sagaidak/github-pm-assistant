package cz.cvut.pmassistant.tenant.web;

import static org.mockito.ArgumentMatchers.any;
import static org.mockito.ArgumentMatchers.eq;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.when;
import static org.springframework.security.test.web.servlet.request.SecurityMockMvcRequestPostProcessors.oauth2Login;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.get;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.jsonPath;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.status;

import java.util.List;

import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.webmvc.test.autoconfigure.WebMvcTest;
import org.springframework.test.context.ActiveProfiles;
import org.springframework.test.context.bean.override.mockito.MockitoBean;
import org.springframework.test.web.servlet.MockMvc;

import cz.cvut.pmassistant.github.GitHubUserClient;
import cz.cvut.pmassistant.github.model.ProjectSummary;
import cz.cvut.pmassistant.tenant.InstallationNotAccessibleException;
import cz.cvut.pmassistant.tenant.OnboardingService;
import cz.cvut.pmassistant.tenant.OnboardingService.ProjectChoices;
import cz.cvut.pmassistant.tenant.OnboardingService.RepositoryChoice;
import cz.cvut.pmassistant.tenant.OnboardingService.Unavailable;
import cz.cvut.pmassistant.tenant.UserGitHubAccess;

/** The JSON the "create a workspace" screens read. */
@WebMvcTest(InstallationResourcesController.class)
@ActiveProfiles("test")
class InstallationResourcesControllerTest {

	@Autowired
	MockMvc mvc;
	@MockitoBean
	UserGitHubAccess userGitHub;
	@MockitoBean
	OnboardingService onboarding;

	private final GitHubUserClient userClient = mock(GitHubUserClient.class);

	@BeforeEach
	void signedInUserHasAToken() {
		when(userGitHub.clientFor(any())).thenReturn(userClient);
	}

	@Test
	void repositoriesAreListedWithTheReasonWhenOneCannotBeChosen() throws Exception {
		when(onboarding.repositories(userClient, 11)).thenReturn(List.of(
				new RepositoryChoice(4242, "cvut-team", "free", false, null),
				new RepositoryChoice(4243, "cvut-team", "taken", true, Unavailable.ALREADY_IN_A_WORKSPACE)));

		mvc.perform(get("/api/github/installations/11/repositories").with(oauth2Login()))
				.andExpect(status().isOk()).andExpect(jsonPath("$[0].name").value("free"))
				.andExpect(jsonPath("$[0].selectable").value(true))
				.andExpect(jsonPath("$[1].selectable").value(false))
				.andExpect(jsonPath("$[1].unavailable").value("ALREADY_IN_A_WORKSPACE"));
	}

	@Test
	void boardsAreListedWithAReasonWhenThereAreNone() throws Exception {
		when(onboarding.projects(userClient, 11))
				.thenReturn(new ProjectChoices(List.of(new ProjectSummary("PVT_x", 3, "Sprint board")), null));
		when(onboarding.projects(userClient, 12)).thenReturn(new ProjectChoices(List.of(), "PERSONAL_ACCOUNT"));

		mvc.perform(get("/api/github/installations/11/projects").with(oauth2Login())).andExpect(status().isOk())
				.andExpect(jsonPath("$.projects[0].title").value("Sprint board"));
		mvc.perform(get("/api/github/installations/12/projects").with(oauth2Login())).andExpect(status().isOk())
				.andExpect(jsonPath("$.unavailableReason").value("PERSONAL_ACCOUNT"));
	}

	@Test
	void anInstallationOfSomeoneElseIsForbidden() throws Exception {
		when(onboarding.repositories(eq(userClient), eq(99L))).thenThrow(new InstallationNotAccessibleException(99));

		mvc.perform(get("/api/github/installations/99/repositories").with(oauth2Login()))
				.andExpect(status().isForbidden());
	}
}
