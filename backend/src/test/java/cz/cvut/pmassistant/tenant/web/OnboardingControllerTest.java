package cz.cvut.pmassistant.tenant.web;

import static org.assertj.core.api.Assertions.assertThat;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.ArgumentMatchers.anyLong;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.never;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.when;
import static org.springframework.security.test.web.servlet.request.SecurityMockMvcRequestPostProcessors.oauth2Login;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.get;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.header;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.jsonPath;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.status;

import java.time.Instant;
import java.util.List;
import java.util.Map;

import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.webmvc.test.autoconfigure.WebMvcTest;
import org.springframework.test.context.ActiveProfiles;
import org.springframework.test.context.bean.override.mockito.MockitoBean;
import org.springframework.test.web.servlet.MockMvc;

import cz.cvut.pmassistant.github.GitHubUserClient;
import cz.cvut.pmassistant.github.model.Installation;
import cz.cvut.pmassistant.github.model.ProjectSummary;
import cz.cvut.pmassistant.tenant.InstallationService;
import cz.cvut.pmassistant.tenant.OnboardingService;
import cz.cvut.pmassistant.tenant.OnboardingService.ProjectChoices;
import cz.cvut.pmassistant.tenant.OnboardingService.RepositoryChoice;
import cz.cvut.pmassistant.tenant.OnboardingService.Unavailable;
import cz.cvut.pmassistant.tenant.UserGitHubAccess;

/** The GitHub steps of onboarding: the install link, the page GitHub returns to, and the lists to choose from. */
@WebMvcTest(OnboardingController.class)
@ActiveProfiles("test")
class OnboardingControllerTest {

	private static final Installation VISIBLE = new Installation(11,
			new Installation.Account(77, "cvut-team", "Organization"), "selected", Map.of(), null, Instant.EPOCH,
			Instant.EPOCH);

	@Autowired
	MockMvc mvc;
	@MockitoBean
	UserGitHubAccess userGitHub;
	@MockitoBean
	InstallationService installations;
	@MockitoBean
	OnboardingService onboarding;

	private final GitHubUserClient userClient = mock(GitHubUserClient.class);

	@BeforeEach
	void userSeesOneInstallation() {
		when(userGitHub.clientFor(any())).thenReturn(userClient);
		when(userClient.listInstallations()).thenReturn(List.of(VISIBLE));
	}

	@Test
	void anInstallationOfTheUserIsStoredAndTheUserGoesOnToCreateAWorkspace() throws Exception {
		mvc.perform(get("/github/setup").param("installation_id", "11").param("setup_action", "install")
				.with(oauth2Login())).andExpect(status().isFound())
				.andExpect(header().string("Location", "/workspaces/new?installation_id=11"));

		verify(installations).acceptFromSetup(11, List.of(VISIBLE));
	}

	@Test
	void aRequestThatWaitsForTheOrganizationOwnerStoresNothing() throws Exception {
		mvc.perform(get("/github/setup").param("setup_action", "request").with(oauth2Login()))
				.andExpect(status().isFound()).andExpect(header().string("Location", "/workspaces/new?pending=true"));

		verify(installations, never()).acceptFromSetup(anyLong(), any());
	}

	@Test
	void theCallbackNeedsASignIn() throws Exception {
		mvc.perform(get("/github/setup").param("installation_id", "11")).andExpect(status().is3xxRedirection());

		verify(installations, never()).acceptFromSetup(anyLong(), any());
	}

	@Test
	void theInstallLinkIsBuiltFromTheAppSlugEvenWhenAWholeUrlWasGiven() throws Exception {
		mvc.perform(get("/api/github/install-url").with(oauth2Login())).andExpect(status().isOk())
				.andExpect(jsonPath("$.url").value("https://github.com/apps/test-app/installations/new"));

		assertThat(OnboardingController.installLink("https://github.com/apps/pm-assistant-gleb/"))
				.isEqualTo("https://github.com/apps/pm-assistant-gleb/installations/new");
		assertThat(OnboardingController.installLink(" pm-assistant-gleb "))
				.isEqualTo("https://github.com/apps/pm-assistant-gleb/installations/new");
	}

	@Test
	void theInstallationsOfTheUserAreListedForTheFirstStep() throws Exception {
		mvc.perform(get("/api/github/installations").with(oauth2Login())).andExpect(status().isOk())
				.andExpect(jsonPath("$[0].id").value(11)).andExpect(jsonPath("$[0].accountLogin").value("cvut-team"))
				.andExpect(jsonPath("$[0].accountType").value("Organization"))
				.andExpect(jsonPath("$[0].suspended").value(false));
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
}
