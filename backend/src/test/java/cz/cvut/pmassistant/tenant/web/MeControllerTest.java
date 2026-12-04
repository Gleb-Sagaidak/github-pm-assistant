package cz.cvut.pmassistant.tenant.web;

import static org.mockito.Mockito.when;
import static org.springframework.security.test.web.servlet.request.SecurityMockMvcRequestPostProcessors.oauth2Login;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.get;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.jsonPath;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.status;

import java.time.Instant;
import java.util.List;
import java.util.UUID;

import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.webmvc.test.autoconfigure.WebMvcTest;
import org.springframework.context.annotation.Import;
import org.springframework.test.context.ActiveProfiles;
import org.springframework.test.context.bean.override.mockito.MockitoBean;
import org.springframework.test.web.servlet.MockMvc;

import cz.cvut.pmassistant.tenant.CurrentUser;
import cz.cvut.pmassistant.tenant.WorkspaceAccessService;
import cz.cvut.pmassistant.tenant.WorkspaceService;
import cz.cvut.pmassistant.tenant.WorkspaceView;

/** {@code GET /api/me}: the header of the UI. */
@WebMvcTest(MeController.class)
@Import(TenantWebConfig.class)
@ActiveProfiles("test")
class MeControllerTest {

	private static final UUID APP_USER = UUID.fromString("00000000-0000-0000-0000-0000000000a1");
	private static final UUID WORKSPACE = UUID.fromString("00000000-0000-0000-0000-0000000000b1");

	@Autowired
	MockMvc mvc;
	@MockitoBean
	WorkspaceService workspaces;
	@MockitoBean
	WorkspaceAccessService access;

	@Test
	void theUserSeesTheirNameTheirAvatarAndTheirWorkspaces() throws Exception {
		when(workspaces.listOwnedBy(APP_USER)).thenReturn(List.of(new WorkspaceView(WORKSPACE, "Team A", 11,
				"cvut-team", true, null, List.of(), Instant.EPOCH)));

		mvc.perform(get("/api/me").with(oauth2Login().attributes(attributes -> {
			attributes.put("id", 5001);
			attributes.put("login", "ada");
			attributes.put("name", "Ada L.");
			attributes.put("avatar_url", "https://avatars.example/ada.png");
			attributes.put(CurrentUser.APP_USER_ID_ATTRIBUTE, APP_USER);
		}))).andExpect(status().isOk()).andExpect(jsonPath("$.login").value("ada"))
				.andExpect(jsonPath("$.name").value("Ada L."))
				.andExpect(jsonPath("$.avatarUrl").value("https://avatars.example/ada.png"))
				.andExpect(jsonPath("$.workspaces[0].id").value(WORKSPACE.toString()))
				.andExpect(jsonPath("$.workspaces[0].name").value("Team A"));
	}
}
