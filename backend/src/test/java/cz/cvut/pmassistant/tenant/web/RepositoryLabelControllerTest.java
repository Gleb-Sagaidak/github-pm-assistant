package cz.cvut.pmassistant.tenant.web;

import static org.mockito.ArgumentMatchers.any;
import static org.mockito.Mockito.never;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.when;
import static org.springframework.security.test.web.servlet.request.SecurityMockMvcRequestPostProcessors.csrf;
import static org.springframework.security.test.web.servlet.request.SecurityMockMvcRequestPostProcessors.oauth2Login;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.get;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.post;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.put;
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
import org.springframework.http.MediaType;
import org.springframework.test.context.ActiveProfiles;
import org.springframework.test.context.bean.override.mockito.MockitoBean;
import org.springframework.test.web.servlet.MockMvc;
import org.springframework.test.web.servlet.request.RequestPostProcessor;

import cz.cvut.pmassistant.api.ApiException;
import cz.cvut.pmassistant.tenant.CurrentUser;
import cz.cvut.pmassistant.tenant.WorkspaceAccessService;
import cz.cvut.pmassistant.tenant.WorkspaceRef;
import cz.cvut.pmassistant.tenant.labels.LabelRole;
import cz.cvut.pmassistant.tenant.labels.LabelSyncService;
import cz.cvut.pmassistant.tenant.labels.LabelSyncService.SyncResult;
import cz.cvut.pmassistant.tenant.labels.RepositoryLabelService;
import cz.cvut.pmassistant.tenant.labels.RepositoryLabelService.LabelView;
import cz.cvut.pmassistant.tenant.labels.RepositoryLabelService.RepositoryLabels;
import cz.cvut.pmassistant.tenant.labels.RepositoryLabelService.RoleAssignment;
import cz.cvut.pmassistant.tenant.labels.RoleSource;

/** The label endpoints: owner only, labels and roles in and out as JSON, and the refresh from GitHub. */
@WebMvcTest(RepositoryLabelController.class)
@Import(TenantWebConfig.class)
@ActiveProfiles("test")
class RepositoryLabelControllerTest {

	private static final UUID APP_USER = UUID.fromString("00000000-0000-0000-0000-0000000000a1");
	private static final UUID WORKSPACE = UUID.fromString("00000000-0000-0000-0000-0000000000b1");
	private static final UUID REPOSITORY = UUID.fromString("00000000-0000-0000-0000-0000000000c1");
	private static final UUID LABEL = UUID.fromString("00000000-0000-0000-0000-0000000000d1");
	private static final CurrentUser ADA = new CurrentUser(APP_USER, 5001, "ada");
	private static final String URL = "/api/workspaces/{wid}/repositories/{rid}/labels";
	private static final WorkspaceRef REF = new WorkspaceRef(WORKSPACE, 11, Set.of(), null);
	private static final RepositoryLabels LABELS = new RepositoryLabels(REPOSITORY, "cvut-team/pm", false,
			Instant.EPOCH, List.of(new LabelView(LABEL, 1, "bug", "d73a4a", null, LabelRole.CATEGORY, RoleSource.USER,
					"A defect", null, false)));

	@Autowired
	MockMvc mvc;
	@MockitoBean
	WorkspaceAccessService access;
	@MockitoBean
	RepositoryLabelService labels;
	@MockitoBean
	LabelSyncService sync;

	@BeforeEach
	void adaOwnsTheWorkspace() {
		when(access.requireOwned(WORKSPACE, ADA)).thenReturn(REF);
	}

	private static RequestPostProcessor ada() {
		return oauth2Login().attributes(attributes -> {
			attributes.put("id", 5001);
			attributes.put("login", "ada");
			attributes.put(CurrentUser.APP_USER_ID_ATTRIBUTE, APP_USER);
		});
	}

	@Test
	void theLabelsOfARepositoryAreListed() throws Exception {
		when(labels.list(REF, REPOSITORY)).thenReturn(LABELS);

		mvc.perform(get(URL, WORKSPACE, REPOSITORY).with(ada())).andExpect(status().isOk())
				.andExpect(jsonPath("$.repository").value("cvut-team/pm"))
				.andExpect(jsonPath("$.confirmed").value(false))
				.andExpect(jsonPath("$.labels[0].role").value("CATEGORY"));
	}

	@Test
	void rolesAreSentAsAListOfAssignments() throws Exception {
		when(labels.assign(REF, REPOSITORY, List.of(new RoleAssignment(LABEL, LabelRole.PRIORITY, "Urgent", 1))))
				.thenReturn(LABELS);

		mvc.perform(put(URL, WORKSPACE, REPOSITORY).with(ada()).with(csrf()).contentType(MediaType.APPLICATION_JSON)
				.content("""
						[{"labelId": "%s", "role": "PRIORITY", "definition": "Urgent", "priorityRank": 1}]
						""".formatted(LABEL))).andExpect(status().isOk());
	}

	@Test
	void theRolesAreConfirmedInTheNameOfTheSignedInUser() throws Exception {
		when(labels.confirm(REF, REPOSITORY, ADA)).thenReturn(LABELS);

		mvc.perform(post(URL + "/confirm", WORKSPACE, REPOSITORY).with(ada()).with(csrf()))
				.andExpect(status().isOk());

		verify(labels).confirm(REF, REPOSITORY, ADA);
	}

	@Test
	void whatTheSynchronizationChangedIsReturned() throws Exception {
		when(sync.syncRepository(REF, REPOSITORY)).thenReturn(new SyncResult(3, 1, 0));

		mvc.perform(post(URL + "/sync", WORKSPACE, REPOSITORY).with(ada()).with(csrf())).andExpect(status().isOk())
				.andExpect(jsonPath("$.added").value(3)).andExpect(jsonPath("$.updated").value(1))
				.andExpect(jsonPath("$.removed").value(0));
	}

	@Test
	void aWorkspaceOfSomeoneElseIsNotFoundForEveryEndpointAndNothingIsTouched() throws Exception {
		UUID foreign = UUID.randomUUID();
		when(access.requireOwned(foreign, ADA)).thenThrow(ApiException.notFound("Workspace of bob"));

		mvc.perform(get(URL, foreign, REPOSITORY).with(ada())).andExpect(status().isNotFound());
		mvc.perform(put(URL, foreign, REPOSITORY).with(ada()).with(csrf()).contentType(MediaType.APPLICATION_JSON)
				.content("[]")).andExpect(status().isNotFound());
		mvc.perform(post(URL + "/confirm", foreign, REPOSITORY).with(ada()).with(csrf()))
				.andExpect(status().isNotFound());
		mvc.perform(post(URL + "/sync", foreign, REPOSITORY).with(ada()).with(csrf()))
				.andExpect(status().isNotFound());

		verify(labels, never()).list(any(), any());
		verify(labels, never()).assign(any(), any(), any());
		verify(labels, never()).confirm(any(), any(), any());
		verify(sync, never()).syncRepository(any(), any());
	}
}
