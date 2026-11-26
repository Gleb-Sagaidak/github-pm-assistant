package cz.cvut.pmassistant.agent.run;

import static org.mockito.ArgumentMatchers.any;
import static org.mockito.Mockito.never;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.when;
import static org.springframework.security.test.web.servlet.request.SecurityMockMvcRequestPostProcessors.csrf;
import static org.springframework.security.test.web.servlet.request.SecurityMockMvcRequestPostProcessors.oauth2Login;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.post;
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
import org.springframework.test.context.ActiveProfiles;
import org.springframework.test.context.bean.override.mockito.MockitoBean;
import org.springframework.test.web.servlet.MockMvc;
import org.springframework.test.web.servlet.request.RequestPostProcessor;

import cz.cvut.pmassistant.agent.FailureReason;
import cz.cvut.pmassistant.agent.quota.RunQuotaService.Decision;
import cz.cvut.pmassistant.agent.quota.RunQuotaService.Rejection;
import cz.cvut.pmassistant.tenant.CurrentUser;
import cz.cvut.pmassistant.tenant.RepositoryNotFoundException;
import cz.cvut.pmassistant.tenant.WorkspaceAccessService;
import cz.cvut.pmassistant.tenant.WorkspaceNotFoundException;
import cz.cvut.pmassistant.tenant.WorkspaceRef;
import cz.cvut.pmassistant.tenant.labels.LabelRole;
import cz.cvut.pmassistant.tenant.labels.RepositoryLabelService.LabelView;
import cz.cvut.pmassistant.tenant.labels.RepositoryLabelService.RepositoryLabels;
import cz.cvut.pmassistant.tenant.labels.RoleSource;
import cz.cvut.pmassistant.tenant.web.TenantWebConfig;

/** The "suggest roles" button: owner only, and every way it can fail has its own answer. */
@WebMvcTest(SuggestRolesController.class)
@Import(TenantWebConfig.class)
@ActiveProfiles("test")
class SuggestRolesControllerTest {

	private static final UUID APP_USER = UUID.fromString("00000000-0000-0000-0000-0000000000a1");
	private static final UUID WORKSPACE = UUID.fromString("00000000-0000-0000-0000-0000000000b1");
	private static final UUID REPOSITORY = UUID.fromString("00000000-0000-0000-0000-0000000000c1");
	private static final UUID RUN = UUID.fromString("00000000-0000-0000-0000-0000000000d1");
	private static final CurrentUser ADA = new CurrentUser(APP_USER, 5001, "ada");
	private static final WorkspaceRef REF = new WorkspaceRef(WORKSPACE, 11, Set.of(), null);
	private static final String URL = "/api/workspaces/{wid}/repositories/{rid}/labels/suggest-roles";

	@Autowired
	MockMvc mvc;
	@MockitoBean
	WorkspaceAccessService access;
	@MockitoBean
	SuggestRolesService suggestions;

	private static RequestPostProcessor ada() {
		return oauth2Login().attributes(attributes -> {
			attributes.put("id", 5001);
			attributes.put("login", "ada");
			attributes.put(CurrentUser.APP_USER_ID_ATTRIBUTE, APP_USER);
		});
	}

	@BeforeEach
	void adaOwnsTheWorkspace() {
		when(access.requireOwned(WORKSPACE, ADA)).thenReturn(REF);
	}

	@Test
	void theSuggestedRolesAreReturnedWithTheRunAndTheCounts() throws Exception {
		LabelView bug = new LabelView(UUID.randomUUID(), 1, "bug", "d73a4a", "Broken", LabelRole.CATEGORY,
				RoleSource.LLM, "Something does not work.", null, false);
		when(suggestions.suggest(REF, ADA, REPOSITORY)).thenReturn(new SuggestRolesService.Result(
				new RepositoryLabels(REPOSITORY, "cvut-team/pm", false, Instant.parse("2026-11-25T10:00:00Z"),
						List.of(bug)), RUN, 1, 0));

		mvc.perform(post(URL, WORKSPACE, REPOSITORY).with(ada()).with(csrf())).andExpect(status().isOk())
				.andExpect(jsonPath("$.runId").value(RUN.toString())).andExpect(jsonPath("$.applied").value(1))
				.andExpect(jsonPath("$.skipped").value(0)).andExpect(jsonPath("$.labels.confirmed").value(false))
				.andExpect(jsonPath("$.labels.labels[0].roleSource").value("LLM"));
	}

	@Test
	void aWorkspaceOfSomeoneElseIsNotFoundAndNobodyIsAsked() throws Exception {
		when(access.requireOwned(WORKSPACE, ADA)).thenThrow(new WorkspaceNotFoundException(WORKSPACE));

		mvc.perform(post(URL, WORKSPACE, REPOSITORY).with(ada()).with(csrf())).andExpect(status().isNotFound());

		verify(suggestions, never()).suggest(any(), any(), any());
	}

	@Test
	void aRepositoryOfAnotherWorkspaceIsNotFound() throws Exception {
		when(suggestions.suggest(REF, ADA, REPOSITORY)).thenThrow(new RepositoryNotFoundException(REPOSITORY));

		mvc.perform(post(URL, WORKSPACE, REPOSITORY).with(ada()).with(csrf())).andExpect(status().isNotFound());
	}

	@Test
	void aWorkspaceOverItsLimitIsToldToWait() throws Exception {
		when(suggestions.suggest(REF, ADA, REPOSITORY)).thenThrow(new RunRejectedException(
				new Decision(Rejection.DAILY_TOKEN_QUOTA_EXCEEDED, "The daily limit is used up")));

		mvc.perform(post(URL, WORKSPACE, REPOSITORY).with(ada()).with(csrf())).andExpect(status().isTooManyRequests())
				.andExpect(jsonPath("$.reason").value("DAILY_TOKEN_QUOTA_EXCEEDED"));
	}

	@Test
	void aRepositoryWithoutLabelsIsAConflict() throws Exception {
		when(suggestions.suggest(REF, ADA, REPOSITORY)).thenThrow(new SuggestRolesService.NoLabelsException("cvut-team/pm"));

		mvc.perform(post(URL, WORKSPACE, REPOSITORY).with(ada()).with(csrf())).andExpect(status().isConflict());
	}

	@Test
	void aModelThatGivesNothingUsableIsABadGatewayThatPointsToTheRun() throws Exception {
		when(suggestions.suggest(REF, ADA, REPOSITORY)).thenThrow(
				new RoleSuggestionFailedException(RUN, FailureReason.INVALID_FINAL_ANSWER, "the answer was invalid twice"));

		mvc.perform(post(URL, WORKSPACE, REPOSITORY).with(ada()).with(csrf())).andExpect(status().isBadGateway())
				.andExpect(jsonPath("$.reason").value("INVALID_FINAL_ANSWER"))
				.andExpect(jsonPath("$.runId").value(RUN.toString()));
	}
}
