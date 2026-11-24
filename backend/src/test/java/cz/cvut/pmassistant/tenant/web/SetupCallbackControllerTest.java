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
import cz.cvut.pmassistant.tenant.InstallationNotAccessibleException;
import cz.cvut.pmassistant.tenant.InstallationService;
import cz.cvut.pmassistant.tenant.UserGitHubAccess;
import cz.cvut.pmassistant.tenant.UserTokenUnavailableException;

/** The page GitHub returns the team lead to, and the link that sends them there. */
@WebMvcTest({ SetupCallbackController.class, GitHubOnboardingController.class })
@ActiveProfiles("test")
class SetupCallbackControllerTest {

	private static final Installation VISIBLE = new Installation(11,
			new Installation.Account(77, "cvut-team", "Organization"), "selected", Map.of(), null, Instant.EPOCH,
			Instant.EPOCH);

	@Autowired
	MockMvc mvc;
	@MockitoBean
	UserGitHubAccess userGitHub;
	@MockitoBean
	InstallationService installations;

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
	void anInstallationIdOfSomeoneElseIsForbidden() throws Exception {
		when(installations.acceptFromSetup(anyLong(), any())).thenThrow(new InstallationNotAccessibleException(99));

		mvc.perform(get("/github/setup").param("installation_id", "99").with(oauth2Login()))
				.andExpect(status().isForbidden())
				.andExpect(jsonPath("$.detail").value("This installation does not belong to your GitHub account"));
	}

	@Test
	void aRequestThatWaitsForTheOrganizationOwnerStoresNothing() throws Exception {
		mvc.perform(get("/github/setup").param("setup_action", "request").with(oauth2Login()))
				.andExpect(status().isFound()).andExpect(header().string("Location", "/workspaces/new?pending=true"));

		verify(installations, never()).acceptFromSetup(anyLong(), any());
	}

	@Test
	void aSessionWithoutAGitHubTokenIsToldToSignInAgain() throws Exception {
		when(userGitHub.clientFor(any())).thenThrow(new UserTokenUnavailableException("gone"));

		mvc.perform(get("/github/setup").param("installation_id", "11").with(oauth2Login()))
				.andExpect(status().isUnauthorized());
	}

	@Test
	void theCallbackNeedsASignIn() throws Exception {
		mvc.perform(get("/github/setup").param("installation_id", "11")).andExpect(status().is3xxRedirection());

		verify(installations, never()).acceptFromSetup(anyLong(), any());
	}

	@Test
	void theInstallLinkIsBuiltFromTheAppSlug() throws Exception {
		mvc.perform(get("/api/github/install-url").with(oauth2Login())).andExpect(status().isOk())
				.andExpect(jsonPath("$.url").value("https://github.com/apps/test-app/installations/new"));
	}

	@Test
	void aSlugGivenAsAWholeUrlStillMakesAWorkingLink() {
		assertThat(InstallLink.forApp("https://github.com/apps/pm-assistant-gleb"))
				.isEqualTo("https://github.com/apps/pm-assistant-gleb/installations/new");
		assertThat(InstallLink.forApp("https://github.com/apps/pm-assistant-gleb/"))
				.isEqualTo("https://github.com/apps/pm-assistant-gleb/installations/new");
		assertThat(InstallLink.forApp("pm-assistant-gleb"))
				.isEqualTo("https://github.com/apps/pm-assistant-gleb/installations/new");
	}
}
