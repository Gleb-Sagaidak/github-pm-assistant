package cz.cvut.pmassistant.tenant.web;

import static org.mockito.ArgumentMatchers.any;
import static org.mockito.Mockito.verifyNoInteractions;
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
import org.springframework.test.context.ActiveProfiles;
import org.springframework.test.context.bean.override.mockito.MockitoBean;
import org.springframework.test.web.servlet.MockMvc;
import org.springframework.test.web.servlet.request.RequestPostProcessor;
import org.springframework.web.bind.annotation.GetMapping;
import org.springframework.web.bind.annotation.RestController;

import cz.cvut.pmassistant.api.ApiException;
import cz.cvut.pmassistant.tenant.CurrentUser;
import cz.cvut.pmassistant.tenant.WorkspaceAccessService;
import cz.cvut.pmassistant.tenant.WorkspaceRef;

/** The owner check in front of every handler under {@code /api/workspaces/{wid}}, and what it hands to the handler. */
@WebMvcTest(WorkspaceGuardTest.PingController.class)
@Import({ WorkspaceGuardTest.PingController.class, TenantWebConfig.class })
@ActiveProfiles("test")
class WorkspaceGuardTest {

	private static final UUID APP_USER = UUID.fromString("00000000-0000-0000-0000-0000000000a1");
	private static final CurrentUser ADA = new CurrentUser(APP_USER, 5001, "ada");

	/** Stands in for the real handlers: it has no access check of its own. */
	@RestController
	static class PingController {

		@GetMapping("/api/workspaces/{wid}/ping")
		String ping(WorkspaceRef workspace, CurrentUser user) {
			return user.login() + "@" + workspace.installationId();
		}
	}

	@Autowired
	MockMvc mvc;
	@MockitoBean
	WorkspaceAccessService access;

	private static RequestPostProcessor ada() {
		return oauth2Login().attributes(attributes -> {
			attributes.put("id", 5001);
			attributes.put("login", "ada");
			attributes.put(CurrentUser.APP_USER_ID_ATTRIBUTE, APP_USER);
		});
	}

	@Test
	void theOwnerReachesTheHandlerWithTheWorkspace() throws Exception {
		UUID wid = UUID.randomUUID();
		when(access.requireOwned(wid, ADA)).thenReturn(new WorkspaceRef(wid, 11, Set.of(), null));

		mvc.perform(get("/api/workspaces/{wid}/ping", wid).with(ada())).andExpect(status().isOk())
				.andExpect(content().string("ada@11"));
	}

	@Test
	void aWorkspaceOfSomeoneElseIsA404WithoutDetails() throws Exception {
		when(access.requireOwned(any(), any())).thenThrow(ApiException.notFound("Workspace of bob"));

		mvc.perform(get("/api/workspaces/{wid}/ping", UUID.randomUUID()).with(ada())).andExpect(status().isNotFound())
				.andExpect(jsonPath("$.detail").value("Not found"));
	}

	@Test
	void anIdThatIsNotAUuidNamesNoWorkspaceEither() throws Exception {
		mvc.perform(get("/api/workspaces/{wid}/ping", "not-a-uuid").with(ada())).andExpect(status().isNotFound());

		verifyNoInteractions(access);
	}

	@Test
	void withoutSigningInThereIsNoAccess() throws Exception {
		mvc.perform(get("/api/workspaces/{wid}/ping", UUID.randomUUID())).andExpect(status().is3xxRedirection());

		verifyNoInteractions(access);
	}
}
