package cz.cvut.pmassistant;

import static org.assertj.core.api.Assertions.assertThat;
import static org.springframework.security.test.web.servlet.request.SecurityMockMvcRequestPostProcessors.csrf;
import static org.springframework.security.test.web.servlet.request.SecurityMockMvcRequestPostProcessors.oauth2Login;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.get;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.request;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.jsonPath;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.status;

import java.sql.Timestamp;
import java.time.Instant;
import java.util.ArrayList;
import java.util.List;
import java.util.UUID;

import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.beans.factory.annotation.Qualifier;
import org.springframework.boot.test.context.SpringBootTest;
import org.springframework.boot.webmvc.test.autoconfigure.AutoConfigureMockMvc;
import org.springframework.context.annotation.Import;
import org.springframework.http.HttpMethod;
import org.springframework.http.MediaType;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.test.context.ActiveProfiles;
import org.springframework.test.web.servlet.MockMvc;
import org.springframework.test.web.servlet.request.RequestPostProcessor;
import org.springframework.web.servlet.mvc.method.RequestMappingInfo;
import org.springframework.web.servlet.mvc.method.annotation.RequestMappingHandlerMapping;

import cz.cvut.pmassistant.tenant.CurrentUser;
import cz.cvut.pmassistant.tenant.UserAccounts;
import cz.cvut.pmassistant.tenant.persistence.TenantFixtures;

/**
 * The main promise of the tenant model, tested end to end against a real database: two team leads, one
 * workspace, and the second one cannot reach anything of the first. Every handler under
 * {@code /api/workspaces/{wid}} is found by looking at the mappings, so a handler added in a later stage is
 * covered without touching this test.
 */
@SpringBootTest
@AutoConfigureMockMvc
@ActiveProfiles("test")
@Import(TestcontainersConfiguration.class)
class TenantIsolationTest {

	private static final String WORKSPACE_PREFIX = "/api/workspaces/{wid}";

	@Autowired
	MockMvc mvc;
	@Autowired
	@Qualifier("requestMappingHandlerMapping")
	RequestMappingHandlerMapping handlerMapping;
	@Autowired
	UserAccounts accounts;
	@Autowired
	JdbcTemplate jdbc;

	private CurrentUser ada;
	private CurrentUser bob;
	private UUID workspace;
	private UUID repository;
	private UUID run;

	@BeforeEach
	void adaHasAWorkspaceWithARepositoryAndALabel() {
		ada = accounts.signIn(5001, "ada", "Ada L.", null);
		bob = accounts.signIn(5002, "bob", "Bob B.", null);
		UUID installation = TenantFixtures.installation(jdbc, "ada-org");
		workspace = UUID.randomUUID();
		repository = UUID.randomUUID();
		Timestamp now = Timestamp.from(Instant.now());
		jdbc.update("insert into workspace (id, name, installation_id, owner_id, created_at) values (?, 'Ada team', ?, ?, ?)",
				workspace, installation, ada.appUserId(), now);
		jdbc.update("""
				insert into workspace_repository (id, workspace_id, github_repo_id, owner, name, added_at)
				values (?, ?, 4242, 'ada-org', 'pm', ?)""", repository, workspace, now);
		jdbc.update("""
				insert into repository_label (id, workspace_repository_id, github_label_id, name, synced_at)
				values (?, ?, 1, 'bug', ?)""", UUID.randomUUID(), repository, now);
		run = UUID.randomUUID();
		jdbc.update("""
				insert into agent_run (id, workspace_id, agent, trigger_source, status, started_at, model)
				values (?, ?, 'triage', 'MANUAL', 'COMPLETED', ?, 'm')""", run, workspace, now);
		// The handlers take the run's id for every {id}, so the suggestion of that run has the same id. Its repository is
		// not in the workspace on purpose: opening it then needs no call to GitHub.
		jdbc.update("""
				insert into suggestion (id, workspace_id, github_repo_id, run_id, agent, issue_number, status, snapshot,
				    snapshot_hash, created_at)
				values (?, ?, 999, ?, 'triage', 1, 'PENDING', '{"title":"Crash"}'::jsonb, 'abc', ?)""", run, workspace,
				run, now);
	}

	@AfterEach
	void clean() {
		TenantFixtures.cleanSuggestions(jdbc);
		jdbc.execute("delete from agent_step");
		jdbc.execute("delete from agent_run");
		TenantFixtures.clean(jdbc);
	}

	private static RequestPostProcessor signedInAs(CurrentUser user) {
		return oauth2Login().attributes(attributes -> {
			attributes.put("id", user.githubUserId());
			attributes.put("login", user.login());
			attributes.put(CurrentUser.APP_USER_ID_ATTRIBUTE, user.appUserId());
		});
	}

	/** Every mapped handler under the workspace path, as (method, path with the real ids filled in). */
	private List<String[]> workspaceHandlers() {
		List<String[]> handlers = new ArrayList<>();
		for (RequestMappingInfo info : handlerMapping.getHandlerMethods().keySet()) {
			for (String pattern : info.getPathPatternsCondition().getPatternValues()) {
				if (!pattern.startsWith(WORKSPACE_PREFIX)) {
					continue;
				}
				String path = pattern.replace("{wid}", workspace.toString()).replace("{rid}", repository.toString())
						.replace("{id}", run.toString()).replaceAll("\\{[^}]+}", UUID.randomUUID().toString());
				for (var method : info.getMethodsCondition().getMethods()) {
					handlers.add(new String[] { method.name(), path });
				}
			}
		}
		return handlers;
	}

	/** Handlers that take a list get an empty list; the one that asks for a triage gets a well-formed request. */
	private static String bodyFor(String path) {
		return path.endsWith("/runs/triage") ? "{\"repoId\":4242,\"issueNumber\":1}" : "[]";
	}

	@Test
	void everyHandlerUnderTheWorkspaceIsNotFoundForAnotherUser() throws Exception {
		List<String[]> handlers = workspaceHandlers();
		assertThat(handlers).as("the handlers are found by their mappings").hasSizeGreaterThanOrEqualTo(5);

		for (String[] handler : handlers) {
			mvc.perform(request(HttpMethod.valueOf(handler[0]), handler[1]).with(signedInAs(bob)).with(csrf())
					.contentType(MediaType.APPLICATION_JSON).content(bodyFor(handler[1])))
					.andExpect(status().isNotFound());
		}

		assertThat(jdbc.queryForObject("select count(*) from audit_event", Integer.class))
				.as("nothing the stranger tried left a trace").isZero();
		assertThat(jdbc.queryForObject("select count(*) from repository_label where role is not null", Integer.class))
				.isZero();
	}

	@Test
	void theOwnerReadsEverythingTheStrangerCannot() throws Exception {
		for (String[] handler : workspaceHandlers()) {
			if (handler[0].equals("GET")) {
				mvc.perform(get(handler[1]).with(signedInAs(ada))).andExpect(status().isOk());
			}
		}
		mvc.perform(get("/api/workspaces/{wid}/repositories/{rid}/labels", workspace, repository)
				.with(signedInAs(ada))).andExpect(status().isOk()).andExpect(jsonPath("$.labels[0].name").value("bug"));
	}

	@Test
	void theWorkspaceListHoldsOnlyTheWorkspacesOfTheSignedInUser() throws Exception {
		mvc.perform(get("/api/workspaces").with(signedInAs(ada))).andExpect(status().isOk())
				.andExpect(jsonPath("$.length()").value(1)).andExpect(jsonPath("$[0].name").value("Ada team"));
		mvc.perform(get("/api/workspaces").with(signedInAs(bob))).andExpect(status().isOk())
				.andExpect(jsonPath("$.length()").value(0));
	}

	/** The API answers 401 and does not redirect to GitHub: the web UI decides itself what to show. */
	@Test
	void withoutSigningInNothingIsReachable() throws Exception {
		for (String[] handler : workspaceHandlers()) {
			mvc.perform(request(HttpMethod.valueOf(handler[0]), handler[1]).with(csrf())
					.contentType(MediaType.APPLICATION_JSON).content(bodyFor(handler[1])))
					.andExpect(status().isUnauthorized());
		}
	}
}
