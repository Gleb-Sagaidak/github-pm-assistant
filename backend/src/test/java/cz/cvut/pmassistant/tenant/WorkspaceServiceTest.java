package cz.cvut.pmassistant.tenant;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;
import static org.mockito.ArgumentMatchers.anyLong;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.when;

import java.time.Instant;
import java.util.List;
import java.util.Map;
import java.util.UUID;

import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.data.jpa.test.autoconfigure.DataJpaTest;
import org.springframework.boot.jdbc.test.autoconfigure.AutoConfigureTestDatabase;
import org.springframework.context.annotation.Import;
import org.springframework.http.HttpStatus;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.test.context.bean.override.mockito.MockitoBean;
import org.springframework.test.context.event.ApplicationEvents;
import org.springframework.test.context.event.RecordApplicationEvents;

import cz.cvut.pmassistant.agent.persistence.PostgresTestConfig;
import cz.cvut.pmassistant.api.ApiException;
import cz.cvut.pmassistant.audit.persistence.AuditEntry;
import cz.cvut.pmassistant.audit.persistence.AuditEntryRepository;
import cz.cvut.pmassistant.audit.persistence.JpaAuditLog;
import cz.cvut.pmassistant.github.GitHubClients;
import cz.cvut.pmassistant.github.GitHubProjectsReader;
import cz.cvut.pmassistant.github.GitHubUserClient;
import cz.cvut.pmassistant.github.model.Installation;
import cz.cvut.pmassistant.github.model.ProjectSummary;
import cz.cvut.pmassistant.github.model.RepoRef;
import cz.cvut.pmassistant.github.model.Repository;
import cz.cvut.pmassistant.github.model.User;
import cz.cvut.pmassistant.tenant.WorkspaceService.CreateWorkspace;
import cz.cvut.pmassistant.tenant.persistence.AppUser;
import cz.cvut.pmassistant.tenant.persistence.AppUserRepository;
import cz.cvut.pmassistant.tenant.persistence.GitHubInstallation;
import cz.cvut.pmassistant.tenant.persistence.GitHubInstallationRepository;
import cz.cvut.pmassistant.tenant.persistence.Workspace;
import cz.cvut.pmassistant.tenant.persistence.WorkspaceRepo;
import cz.cvut.pmassistant.tenant.persistence.WorkspaceRepoRepository;
import cz.cvut.pmassistant.tenant.persistence.WorkspaceRepository;

import jakarta.persistence.EntityManager;

/** Creating a workspace: the user's own GitHub view decides what may be connected, and all or nothing is stored. */
@DataJpaTest
@AutoConfigureTestDatabase(replace = AutoConfigureTestDatabase.Replace.NONE)
@Import({ PostgresTestConfig.class, WorkspaceService.class, InstallationService.class, OnboardingService.class,
		JpaAuditLog.class })
@RecordApplicationEvents
class WorkspaceServiceTest {

	private static final Instant NOW = PostgresTestConfig.NOW;
	private static final User OWNER = new User(777, "cvut-team", null);

	@Autowired
	WorkspaceService service;
	@Autowired
	AppUserRepository users;
	@Autowired
	GitHubInstallationRepository installations;
	@Autowired
	WorkspaceRepository workspaces;
	@Autowired
	WorkspaceRepoRepository repos;
	@Autowired
	AuditEntryRepository audit;
	@Autowired
	ApplicationEvents events;
	@Autowired
	EntityManager em;
	@Autowired
	JdbcTemplate jdbc;
	@MockitoBean
	GitHubClients clients;

	private final GitHubUserClient github = mock(GitHubUserClient.class);
	private final GitHubProjectsReader boards = mock(GitHubProjectsReader.class);
	private CurrentUser ada;

	@BeforeEach
	void adaSeesOneOrganizationWithTwoRepositories() {
		AppUser user = users.save(AppUser.signedUp(5001, "ada", null, null, NOW));
		ada = new CurrentUser(user.getId(), 5001, "ada");
		when(github.listInstallations()).thenReturn(List.of(installation(11, "cvut-team", "Organization", null),
				installation(12, "ada", "User", null)));
		when(github.listInstallationRepositories(11)).thenReturn(
				List.of(repo(4242, "pm", true), repo(4243, "docs", true), repo(4244, "read-only", false)));
		when(github.listInstallationRepositories(12)).thenReturn(List.of(repo(5000, "mine", true)));
		when(clients.projectsReaderFor(anyLong())).thenReturn(boards);
	}

	private static Installation installation(long id, String login, String type, Instant suspendedAt) {
		return new Installation(id, new Installation.Account(id * 10, login, type), "selected", Map.of(), suspendedAt,
				NOW, NOW);
	}

	private static Repository repo(long id, String name, boolean maintain) {
		return new Repository(id, name, "cvut-team/" + name, OWNER, false,
				new Repository.Permissions(false, maintain, true, true, true));
	}

	private CreateWorkspace create(long installationId, Integer board, Long... repoIds) {
		return new CreateWorkspace("  Team A ", installationId, List.of(repoIds), board);
	}

	private int count(String table) {
		em.flush();
		return jdbc.queryForObject("select count(*) from " + table, Integer.class);
	}

	@Test
	void aWorkspaceIsCreatedForTheUserWithItsRepositoriesAnAuditEventAndAnEvent() {
		WorkspaceView created = service.create(ada, github, create(11, null, 4242L, 4243L));

		assertThat(created.name()).isEqualTo("Team A");
		assertThat(created.installationId()).isEqualTo(11);
		assertThat(created.accountLogin()).isEqualTo("cvut-team");
		assertThat(created.installationUsable()).isTrue();
		assertThat(created.repositories()).extracting(WorkspaceView.RepositoryView::name).containsExactly("pm", "docs");
		assertThat(created.repositories()).allMatch(repo -> !repo.labelsConfirmed());
		assertThat(jdbc.queryForObject("select owner_id from workspace where id = ?", UUID.class, created.id()))
				.isEqualTo(ada.appUserId());
		assertThat(count("workspace_repository")).isEqualTo(2);

		AuditEntry entry = audit.findByWorkspaceIdOrderByIdAsc(created.id()).get(0);
		assertThat(entry.getType()).isEqualTo("WORKSPACE_CREATED");
		assertThat(entry.getActor()).isEqualTo("ada");
		assertThat((List<?>) entry.getPayload().get("repoIds")).extracting(id -> ((Number) id).longValue())
				.containsExactly(4242L, 4243L);

		assertThat(events.stream(WorkspaceCreated.class)).singleElement().satisfies(event -> {
			assertThat(event.workspaceId()).isEqualTo(created.id());
			assertThat(event.installationId()).isEqualTo(11);
			assertThat(event.repos()).containsExactly(new RepoRef(4242, "cvut-team", "pm"),
					new RepoRef(4243, "cvut-team", "docs"));
		});
	}

	@Test
	void anInstallationNotYetStoredIsStoredFromWhatGitHubShowsTheUser() {
		service.create(ada, github, create(11, null, 4242L));

		assertThat(count("github_installation")).isEqualTo(1);
	}

	@Test
	void aRepositoryAlreadyInAWorkspaceIsRefusedAndNothingIsCreated() {
		service.create(ada, github, create(11, null, 4242L));
		int before = count("workspace");

		assertThatThrownBy(() -> service.create(ada, github, create(11, null, 4243L, 4242L)))
				.isInstanceOfSatisfying(ApiException.class,
						e -> assertThat(e.getBody().getProperties()).containsEntry("reason", "REPOSITORY_TAKEN"))
				.hasFieldOrPropertyWithValue("statusCode", HttpStatus.CONFLICT);

		assertThat(count("workspace")).isEqualTo(before);
		assertThat(count("workspace_repository")).isEqualTo(1);
	}

	@Test
	void aRepositoryTheUserDoesNotMaintainIsRefused() {
		assertThatThrownBy(() -> service.create(ada, github, create(11, null, 4242L, 4244L)))
				.isInstanceOfSatisfying(ApiException.class,
						e -> assertThat(e.getBody().getProperties()).containsEntry("reason", "REPOSITORY_NOT_PERMITTED"))
				.hasFieldOrPropertyWithValue("statusCode", HttpStatus.FORBIDDEN);

		assertThat(count("workspace")).isZero();
	}

	@Test
	void aRepositoryTheUserCannotSeeIsRefusedTheSameWay() {
		assertThatThrownBy(() -> service.create(ada, github, create(11, null, 9999L)))
				.isInstanceOfSatisfying(ApiException.class,
						e -> assertThat(e.getBody().getProperties()).containsEntry("reason", "REPOSITORY_NOT_PERMITTED"))
				.hasFieldOrPropertyWithValue("statusCode", HttpStatus.FORBIDDEN);
	}

	@Test
	void anInstallationOfSomeoneElseIsRefused() {
		assertThatThrownBy(() -> service.create(ada, github, create(99, null, 4242L)))
				.isInstanceOf(ApiException.class)
				.hasFieldOrPropertyWithValue("statusCode", HttpStatus.FORBIDDEN);

		assertThat(count("workspace")).isZero();
	}

	@Test
	void aSuspendedInstallationIsRefused() {
		when(github.listInstallations()).thenReturn(List.of(installation(11, "cvut-team", "Organization", NOW)));

		assertThatThrownBy(() -> service.create(ada, github, create(11, null, 4242L)))
				.isInstanceOfSatisfying(ApiException.class,
						e -> assertThat(e.getBody().getProperties()).containsEntry("reason", "INSTALLATION_UNUSABLE"))
				.hasFieldOrPropertyWithValue("statusCode", HttpStatus.CONFLICT);
	}

	@Test
	void aBoardOfTheOrganizationIsStoredWithItsNodeId() {
		when(boards.listProjects("cvut-team")).thenReturn(List.of(new ProjectSummary("PVT_x", 3, "Sprint board")));

		WorkspaceView created = service.create(ada, github, create(11, 3, 4242L));

		assertThat(created.projectNumber()).isEqualTo(3);
		em.flush();
		assertThat(jdbc.queryForObject("select project_node_id from workspace where id = ?", String.class,
				created.id())).isEqualTo("PVT_x");
	}

	@Test
	void aBoardThatDoesNotExistOrBelongsToAPersonalAccountIsRefused() {
		when(boards.listProjects("cvut-team")).thenReturn(List.of(new ProjectSummary("PVT_x", 3, "Sprint board")));

		assertThatThrownBy(() -> service.create(ada, github, create(11, 7, 4242L)))
				.isInstanceOfSatisfying(ApiException.class,
						e -> assertThat(e.getBody().getProperties()).containsEntry("reason", "PROJECT_NOT_AVAILABLE"))
				.hasFieldOrPropertyWithValue("statusCode", HttpStatus.BAD_REQUEST);
		assertThatThrownBy(() -> service.create(ada, github, create(12, 1, 5000L)))
				.isInstanceOfSatisfying(ApiException.class,
						e -> assertThat(e.getBody().getProperties()).containsEntry("reason", "PROJECT_NOT_AVAILABLE"))
				.hasFieldOrPropertyWithValue("statusCode", HttpStatus.BAD_REQUEST);
	}

	@Test
	void aUserSeesOnlyTheirOwnWorkspaces() {
		WorkspaceView mine = service.create(ada, github, create(11, null, 4242L));
		AppUser bobUser = users.save(AppUser.signedUp(5002, "bob", null, null, NOW));
		GitHubInstallation bobInstallation = installations
				.save(GitHubInstallation.seen(installation(50, "bob-org", "Organization", null), NOW));
		Workspace bobs = workspaces
				.save(Workspace.create("Bob's", bobInstallation.getId(), null, null, bobUser.getId(), NOW));
		repos.save(WorkspaceRepo.connect(bobs.getId(), new RepoRef(7000, "bob-org", "x"), NOW));
		em.flush();

		assertThat(service.listOwnedBy(ada.appUserId())).extracting(WorkspaceView::id).containsExactly(mine.id());
		assertThat(service.get(mine.id(), ada.appUserId()).name()).isEqualTo("Team A");
		assertThatThrownBy(() -> service.get(bobs.getId(), ada.appUserId()))
				.isInstanceOf(ApiException.class)
				.hasFieldOrPropertyWithValue("statusCode", HttpStatus.NOT_FOUND);
	}
}
