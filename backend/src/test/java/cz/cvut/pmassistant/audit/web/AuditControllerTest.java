package cz.cvut.pmassistant.audit.web;

import static org.mockito.ArgumentMatchers.any;
import static org.mockito.ArgumentMatchers.eq;
import static org.mockito.Mockito.never;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.when;
import static org.springframework.security.test.web.servlet.request.SecurityMockMvcRequestPostProcessors.oauth2Login;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.get;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.jsonPath;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.status;

import java.time.Instant;
import java.util.List;
import java.util.Map;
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

import cz.cvut.pmassistant.api.ApiException;
import cz.cvut.pmassistant.tenant.CurrentUser;
import cz.cvut.pmassistant.tenant.WorkspaceAccessService;
import cz.cvut.pmassistant.tenant.WorkspaceRef;
import cz.cvut.pmassistant.tenant.web.TenantWebConfig;

/** The audit API over HTTP: the query parameters reach the search, and a foreign workspace is not found. */
@WebMvcTest(AuditController.class)
@Import(TenantWebConfig.class)
@ActiveProfiles("test")
class AuditControllerTest {

	private static final UUID APP_USER = UUID.fromString("00000000-0000-0000-0000-0000000000a1");
	private static final UUID WORKSPACE = UUID.fromString("00000000-0000-0000-0000-0000000000b1");
	private static final UUID RUN = UUID.fromString("00000000-0000-0000-0000-0000000000d1");
	private static final CurrentUser ADA = new CurrentUser(APP_USER, 5001, "ada");
	private static final WorkspaceRef REF = new WorkspaceRef(WORKSPACE, 11, Set.of(), null);
	private static final String PATH = "/api/workspaces/{wid}/audit";

	@Autowired
	MockMvc mvc;
	@MockitoBean
	WorkspaceAccessService access;
	@MockitoBean
	AuditQueries queries;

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
	void theFiltersAndThePageReachTheSearchAndTheEventsComeBack() throws Exception {
		Instant from = Instant.parse("2026-11-28T10:00:00Z");
		AuditQueries.Filter filter = new AuditQueries.Filter(null, RUN, 12, "TOOL_CALLED", from, null);
		when(queries.search(REF, filter, 2)).thenReturn(new AuditQueries.AuditPage(2, true,
				List.of(new AuditQueries.AuditView(7, from, "TOOL_CALLED", "triage", RUN, null, 12,
						Map.of("tool", "get_issue")))));

		mvc.perform(get(PATH, WORKSPACE).with(ada()).param("runId", RUN.toString()).param("issue", "12")
				.param("type", "TOOL_CALLED").param("from", "2026-11-28T10:00:00Z").param("page", "2"))
				.andExpect(status().isOk()).andExpect(jsonPath("$.page").value(2))
				.andExpect(jsonPath("$.hasMore").value(true)).andExpect(jsonPath("$.events[0].type").value("TOOL_CALLED"))
				.andExpect(jsonPath("$.events[0].payload.tool").value("get_issue"));
	}

	@Test
	void aWorkspaceOfSomeoneElseIsNotFoundAndNothingIsSearched() throws Exception {
		when(access.requireOwned(WORKSPACE, ADA)).thenThrow(ApiException.notFound("Workspace of bob"));

		mvc.perform(get(PATH, WORKSPACE).with(ada())).andExpect(status().isNotFound());

		verify(queries, never()).search(any(), any(), eq(0));
	}
}
