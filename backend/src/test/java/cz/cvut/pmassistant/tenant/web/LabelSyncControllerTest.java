package cz.cvut.pmassistant.tenant.web;

import static org.mockito.Mockito.never;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.when;
import static org.mockito.ArgumentMatchers.any;
import static org.springframework.security.test.web.servlet.request.SecurityMockMvcRequestPostProcessors.csrf;
import static org.springframework.security.test.web.servlet.request.SecurityMockMvcRequestPostProcessors.oauth2Login;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.post;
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

import cz.cvut.pmassistant.tenant.CurrentUser;
import cz.cvut.pmassistant.tenant.RepositoryNotFoundException;
import cz.cvut.pmassistant.tenant.WorkspaceAccessService;
import cz.cvut.pmassistant.tenant.WorkspaceNotFoundException;
import cz.cvut.pmassistant.tenant.WorkspaceRef;
import cz.cvut.pmassistant.tenant.labels.LabelSyncService;
import cz.cvut.pmassistant.tenant.labels.LabelSyncService.SyncResult;

/** The refresh button: owner only, and what it changed comes back as JSON. */
@WebMvcTest(LabelSyncController.class)
@Import(TenantWebConfig.class)
@ActiveProfiles("test")
class LabelSyncControllerTest {

	private static final UUID APP_USER = UUID.fromString("00000000-0000-0000-0000-0000000000a1");
	private static final UUID WORKSPACE = UUID.fromString("00000000-0000-0000-0000-0000000000b1");
	private static final UUID REPOSITORY = UUID.fromString("00000000-0000-0000-0000-0000000000c1");
	private static final CurrentUser ADA = new CurrentUser(APP_USER, 5001, "ada");
	private static final String URL = "/api/workspaces/{wid}/repositories/{rid}/labels/sync";

	@Autowired
	MockMvc mvc;
	@MockitoBean
	WorkspaceAccessService access;
	@MockitoBean
	LabelSyncService sync;

	private static RequestPostProcessor ada() {
		return oauth2Login().attributes(attributes -> {
			attributes.put("id", 5001);
			attributes.put("login", "ada");
			attributes.put(CurrentUser.APP_USER_ID_ATTRIBUTE, APP_USER);
		});
	}

	@Test
	void whatTheSynchronizationChangedIsReturned() throws Exception {
		WorkspaceRef workspace = new WorkspaceRef(WORKSPACE, 11, Set.of(), null);
		when(access.requireOwned(WORKSPACE, ADA)).thenReturn(workspace);
		when(sync.syncRepository(workspace, REPOSITORY)).thenReturn(new SyncResult(3, 1, 0));

		mvc.perform(post(URL, WORKSPACE, REPOSITORY).with(ada()).with(csrf())).andExpect(status().isOk())
				.andExpect(jsonPath("$.added").value(3)).andExpect(jsonPath("$.updated").value(1))
				.andExpect(jsonPath("$.removed").value(0));
	}

	@Test
	void aWorkspaceOfSomeoneElseIsNotFoundAndNothingIsSynchronized() throws Exception {
		when(access.requireOwned(WORKSPACE, ADA)).thenThrow(new WorkspaceNotFoundException(WORKSPACE));

		mvc.perform(post(URL, WORKSPACE, REPOSITORY).with(ada()).with(csrf())).andExpect(status().isNotFound());

		verify(sync, never()).syncRepository(any(), any());
	}

	@Test
	void aRepositoryOfAnotherWorkspaceIsNotFound() throws Exception {
		WorkspaceRef workspace = new WorkspaceRef(WORKSPACE, 11, Set.of(), null);
		when(access.requireOwned(WORKSPACE, ADA)).thenReturn(workspace);
		when(sync.syncRepository(workspace, REPOSITORY)).thenThrow(new RepositoryNotFoundException(REPOSITORY));

		mvc.perform(post(URL, WORKSPACE, REPOSITORY).with(ada()).with(csrf())).andExpect(status().isNotFound());
	}
}
