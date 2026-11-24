package cz.cvut.pmassistant.tenant.web;

import static org.mockito.ArgumentMatchers.any;
import static org.mockito.Mockito.when;
import static org.springframework.security.test.web.servlet.request.SecurityMockMvcRequestPostProcessors.oauth2Login;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.get;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.content;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.jsonPath;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.status;

import java.util.Set;
import java.util.UUID;

import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.webmvc.test.autoconfigure.WebMvcTest;
import org.springframework.context.annotation.Import;
import org.springframework.security.oauth2.core.user.OAuth2User;
import org.springframework.test.context.ActiveProfiles;
import org.springframework.test.context.bean.override.mockito.MockitoBean;
import org.springframework.test.web.servlet.MockMvc;
import org.springframework.test.web.servlet.request.RequestPostProcessor;
import org.springframework.web.bind.annotation.GetMapping;
import org.springframework.web.bind.annotation.PathVariable;
import org.springframework.web.bind.annotation.RestController;

import cz.cvut.pmassistant.tenant.CurrentUser;
import cz.cvut.pmassistant.tenant.UserTokenUnavailableException;
import cz.cvut.pmassistant.tenant.WorkspaceAccessService;
import cz.cvut.pmassistant.tenant.WorkspaceNotFoundException;
import cz.cvut.pmassistant.tenant.WorkspaceRef;

/** The web side of access: {@link CurrentUser} reaches the handler and the tenant exceptions become 404 and 401. */
@WebMvcTest(ApiExceptionHandlerTest.PingController.class)
@Import({ ApiExceptionHandlerTest.PingController.class, TenantWebConfig.class })
@ActiveProfiles("test")
class ApiExceptionHandlerTest {

	private static final UUID APP_USER = UUID.fromString("00000000-0000-0000-0000-0000000000a1");

	/** Stands in for the real handlers under {@code /api/workspaces/{wid}}: first line is the access check. */
	@RestController
	static class PingController {

		private final WorkspaceAccessService access;

		PingController(WorkspaceAccessService access) {
			this.access = access;
		}

		@GetMapping("/api/workspaces/{wid}/ping")
		String ping(@PathVariable UUID wid, CurrentUser user) {
			access.requireOwned(wid, user);
			return user.login();
		}
	}

	@Autowired
	MockMvc mvc;
	@MockitoBean
	WorkspaceAccessService access;

	private static RequestPostProcessor signedInAs(String login) {
		return oauth2Login().attributes(attributes -> {
			attributes.put("id", 5001);
			attributes.put("login", login);
			attributes.put(CurrentUser.APP_USER_ID_ATTRIBUTE, APP_USER);
		});
	}

	@Test
	void theCurrentUserReachesTheHandler() throws Exception {
		UUID wid = UUID.randomUUID();
		when(access.requireOwned(wid, new CurrentUser(APP_USER, 5001, "ada")))
				.thenReturn(new WorkspaceRef(wid, 11, Set.of(), null));

		mvc.perform(get("/api/workspaces/{wid}/ping", wid).with(signedInAs("ada"))).andExpect(status().isOk())
				.andExpect(content().string("ada"));
	}

	@Test
	void aWorkspaceOfSomeoneElseIsA404WithoutDetails() throws Exception {
		UUID wid = UUID.randomUUID();
		when(access.requireOwned(any(), any())).thenThrow(new WorkspaceNotFoundException(wid));

		mvc.perform(get("/api/workspaces/{wid}/ping", wid).with(signedInAs("bob"))).andExpect(status().isNotFound())
				.andExpect(jsonPath("$.detail").value("Not found"));
	}

	@Test
	void aMissingGitHubTokenIsA401() throws Exception {
		when(access.requireOwned(any(), any())).thenThrow(new UserTokenUnavailableException("gone"));

		mvc.perform(get("/api/workspaces/{wid}/ping", UUID.randomUUID()).with(signedInAs("ada")))
				.andExpect(status().isUnauthorized());
	}

	@Test
	void withoutSigningInThereIsNoAccess() throws Exception {
		mvc.perform(get("/api/workspaces/{wid}/ping", UUID.randomUUID())).andExpect(status().is3xxRedirection());
	}
}
