package cz.cvut.pmassistant.config;

import static org.springframework.security.test.web.servlet.request.SecurityMockMvcRequestPostProcessors.oauth2Login;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.get;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.post;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.cookie;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.forwardedUrl;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.header;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.status;

import java.util.List;
import java.util.UUID;

import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.webmvc.test.autoconfigure.WebMvcTest;
import org.springframework.context.annotation.Import;
import org.springframework.http.MediaType;
import org.springframework.test.context.ActiveProfiles;
import org.springframework.test.context.bean.override.mockito.MockitoBean;
import org.springframework.test.web.servlet.MockMvc;
import org.springframework.test.web.servlet.request.RequestPostProcessor;
import org.springframework.web.bind.annotation.GetMapping;
import org.springframework.web.bind.annotation.PostMapping;
import org.springframework.web.bind.annotation.RestController;

import cz.cvut.pmassistant.tenant.CurrentUser;
import cz.cvut.pmassistant.tenant.UserGitHubAccess;
import cz.cvut.pmassistant.tenant.WorkspaceAccessService;
import cz.cvut.pmassistant.tenant.WorkspaceService;
import cz.cvut.pmassistant.tenant.web.SignInUserService;
import cz.cvut.pmassistant.tenant.web.TenantWebConfig;

import jakarta.servlet.http.Cookie;

/**
 * The rules of {@link SecurityConfig} as the web UI meets them: 401 for the API, the CSRF cookie, open pages. The
 * CSRF token is read from the cookie and sent back in the header, as the UI does, and not with the test helper
 * {@code csrf()}, which replaces the token repository of the filter for the tests that follow it.
 */
@WebMvcTest(controllers = SpaController.class)
@Import({ SecurityConfig.class, TenantWebConfig.class, SecurityConfigTest.AnApiHandler.class })
@ActiveProfiles("test")
class SecurityConfigTest {

	/** A stand-in for any handler under {@code /api}, so the test needs no real service. */
	@RestController
	static class AnApiHandler {

		@GetMapping("/api/ping")
		String get() {
			return "pong";
		}

		@PostMapping("/api/ping")
		String post() {
			return "pong";
		}
	}

	@Autowired
	MockMvc mvc;
	@MockitoBean
	SignInUserService signInUserService;
	@MockitoBean
	WorkspaceService workspaces;
	@MockitoBean
	WorkspaceAccessService access;
	@MockitoBean
	UserGitHubAccess userGitHub;

	@Test
	void theApiAnswers401WithoutALoginInsteadOfSendingTheBrowserToGitHub() throws Exception {
		mvc.perform(get("/api/ping").accept(MediaType.APPLICATION_JSON)).andExpect(status().isUnauthorized());
		mvc.perform(get("/api/ping")).andExpect(status().isUnauthorized());
	}

	@Test
	void theApiOpensForASignedInUser() throws Exception {
		mvc.perform(get("/api/ping").with(user())).andExpect(status().isOk());
	}

	@Test
	void theCsrfTokenIsHandedOutInACookieTheUiCanRead() throws Exception {
		mvc.perform(get("/api/ping").with(user())).andExpect(cookie().exists("XSRF-TOKEN"))
				.andExpect(cookie().httpOnly("XSRF-TOKEN", false));
	}

	@Test
	void aChangeWithoutTheCsrfTokenIsForbiddenAndWithItIsAllowed() throws Exception {
		mvc.perform(post("/api/ping").with(user())).andExpect(status().isForbidden());

		Cookie token = mvc.perform(get("/api/ping").with(user())).andReturn().getResponse().getCookie("XSRF-TOKEN");
		mvc.perform(post("/api/ping").with(user()).cookie(token).header("X-XSRF-TOKEN", token.getValue()))
				.andExpect(status().isOk());
		mvc.perform(post("/api/ping").with(user()).cookie(token).header("X-XSRF-TOKEN", "forged"))
				.andExpect(status().isForbidden());
	}

	@Test
	void thePagesOfTheUiAreOpenAndGoToTheSinglePage() throws Exception {
		for (String route : List.of("/", "/signin", "/workspaces", "/workspaces/new",
				"/w/00000000-0000-0000-0000-0000000000b1/suggestions/" + UUID.randomUUID())) {
			mvc.perform(get(route)).andExpect(status().isOk()).andExpect(forwardedUrl("/index.html"));
		}
	}

	@Test
	void theSetupPageOfGitHubNeedsALogin() throws Exception {
		mvc.perform(get("/github/setup")).andExpect(status().is3xxRedirection())
				.andExpect(header().string("Location", "/oauth2/authorization/github"));
	}

	@Test
	void signingOutAnswersWithAStatusInsteadOfARedirect() throws Exception {
		Cookie token = mvc.perform(get("/api/ping").with(user())).andReturn().getResponse().getCookie("XSRF-TOKEN");
		mvc.perform(post("/logout").with(user()).cookie(token).header("X-XSRF-TOKEN", token.getValue()))
				.andExpect(status().isOk()).andExpect(header().doesNotExist("Location"));
	}

	private static RequestPostProcessor user() {
		return oauth2Login().attributes(attributes -> {
			attributes.put("id", 5001);
			attributes.put("login", "ada");
			attributes.put(CurrentUser.APP_USER_ID_ATTRIBUTE, UUID.fromString("00000000-0000-0000-0000-0000000000a1"));
		});
	}
}
