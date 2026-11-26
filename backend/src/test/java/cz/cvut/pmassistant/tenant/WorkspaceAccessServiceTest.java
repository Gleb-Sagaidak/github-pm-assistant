package cz.cvut.pmassistant.tenant;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;

import java.time.Instant;
import java.util.Map;
import java.util.UUID;

import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.data.jpa.test.autoconfigure.DataJpaTest;
import org.springframework.boot.jdbc.test.autoconfigure.AutoConfigureTestDatabase;
import org.springframework.context.annotation.Import;
import org.springframework.http.HttpStatus;
import org.springframework.jdbc.core.JdbcTemplate;

import cz.cvut.pmassistant.agent.persistence.PostgresTestConfig;
import cz.cvut.pmassistant.api.ApiException;
import cz.cvut.pmassistant.github.model.Installation;
import cz.cvut.pmassistant.github.model.ProjectRef;
import cz.cvut.pmassistant.github.model.RepoRef;
import cz.cvut.pmassistant.tenant.persistence.AppUser;
import cz.cvut.pmassistant.tenant.persistence.AppUserRepository;
import cz.cvut.pmassistant.tenant.persistence.GitHubInstallation;
import cz.cvut.pmassistant.tenant.persistence.GitHubInstallationRepository;
import cz.cvut.pmassistant.tenant.persistence.Workspace;
import cz.cvut.pmassistant.tenant.persistence.WorkspaceRepo;
import cz.cvut.pmassistant.tenant.persistence.WorkspaceRepoRepository;
import cz.cvut.pmassistant.tenant.persistence.WorkspaceRepository;

import jakarta.persistence.EntityManager;

/** A workspace opens for its owner only; everyone else, and every missing id, gets the same "not found". */
@DataJpaTest
@AutoConfigureTestDatabase(replace = AutoConfigureTestDatabase.Replace.NONE)
@Import({ PostgresTestConfig.class, WorkspaceAccessService.class })
class WorkspaceAccessServiceTest {

	private static final Instant NOW = PostgresTestConfig.NOW;

	@Autowired
	WorkspaceAccessService access;
	@Autowired
	AppUserRepository users;
	@Autowired
	GitHubInstallationRepository installations;
	@Autowired
	WorkspaceRepository workspaces;
	@Autowired
	WorkspaceRepoRepository repos;
	@Autowired
	EntityManager em;
	@Autowired
	JdbcTemplate jdbc;

	private CurrentUser signUp(long githubId, String login) {
		AppUser user = users.save(AppUser.signedUp(githubId, login, null, null, NOW));
		return new CurrentUser(user.getId(), githubId, login);
	}

	/** A workspace of {@code owner} on the installation of "cvut-team", with board 3 and one repository. */
	private UUID workspaceOf(CurrentUser owner) {
		GitHubInstallation installation = installations.save(GitHubInstallation.seen(new Installation(11,
				new Installation.Account(77, "cvut-team", "Organization"), "selected", Map.of(), null, NOW, NOW), NOW));
		Workspace workspace = workspaces
				.save(Workspace.create("Team A", installation.getId(), "PVT_x", 3, owner.appUserId(), NOW));
		repos.save(WorkspaceRepo.connect(workspace.getId(), new RepoRef(4242, "cvut-team", "pm"), NOW));
		em.flush();
		return workspace.getId();
	}

	@Test
	void theOwnerGetsWhatTheirAgentsMayTouch() {
		CurrentUser ada = signUp(5001, "ada");
		UUID workspace = workspaceOf(ada);

		WorkspaceRef ref = access.requireOwned(workspace, ada);

		assertThat(ref.workspaceId()).isEqualTo(workspace);
		assertThat(ref.installationId()).as("GitHub's numeric id, not ours").isEqualTo(11);
		assertThat(ref.repos()).containsExactly(new RepoRef(4242, "cvut-team", "pm"));
		assertThat(ref.project()).isEqualTo(new ProjectRef("cvut-team", 3));
	}

	@Test
	void anotherUserGetsNotFound() {
		UUID workspace = workspaceOf(signUp(5001, "ada"));
		CurrentUser bob = signUp(5002, "bob");

		assertThatThrownBy(() -> access.requireOwned(workspace, bob)).isInstanceOf(ApiException.class)
				.hasFieldOrPropertyWithValue("statusCode", HttpStatus.NOT_FOUND);
	}

	@Test
	void anUnknownIdGetsTheSameNotFound() {
		CurrentUser ada = signUp(5001, "ada");

		assertThatThrownBy(() -> access.requireOwned(UUID.randomUUID(), ada))
				.isInstanceOf(ApiException.class)
				.hasFieldOrPropertyWithValue("statusCode", HttpStatus.NOT_FOUND);
	}

	@Test
	void anArchivedWorkspaceIsNotFoundEvenForItsOwner() {
		CurrentUser ada = signUp(5001, "ada");
		UUID workspace = workspaceOf(ada);
		jdbc.update("update workspace set archived_at = now() where id = ?", workspace);
		em.clear();

		assertThatThrownBy(() -> access.requireOwned(workspace, ada)).isInstanceOf(ApiException.class)
				.hasFieldOrPropertyWithValue("statusCode", HttpStatus.NOT_FOUND);
	}

	@Test
	void aWorkspaceWithoutABoardHasNoProject() {
		CurrentUser ada = signUp(5001, "ada");
		GitHubInstallation installation = installations.save(GitHubInstallation.seen(new Installation(12,
				new Installation.Account(78, "ada", "User"), "all", Map.of(), null, NOW, NOW), NOW));
		Workspace workspace = workspaces
				.save(Workspace.create("Mine", installation.getId(), null, null, ada.appUserId(), NOW));
		em.flush();

		WorkspaceRef ref = access.requireOwned(workspace.getId(), ada);

		assertThat(ref.project()).isNull();
		assertThat(ref.repos()).isEmpty();
	}
}
