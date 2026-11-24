package cz.cvut.pmassistant.tenant.persistence;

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
import org.springframework.dao.DataIntegrityViolationException;
import org.springframework.jdbc.core.JdbcTemplate;

import cz.cvut.pmassistant.agent.persistence.PostgresTestConfig;
import cz.cvut.pmassistant.github.model.Installation;
import cz.cvut.pmassistant.github.model.RepoRef;

import jakarta.persistence.EntityManager;

/** The tenant tables and entities in a real Postgres: the mapping matches the migration and the keys hold. */
@DataJpaTest
@AutoConfigureTestDatabase(replace = AutoConfigureTestDatabase.Replace.NONE)
@Import(PostgresTestConfig.class)
class TenantSchemaTest {

	private static final Instant NOW = PostgresTestConfig.NOW;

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

	private static Installation githubInstallation(long id, String type) {
		return new Installation(id, new Installation.Account(77, "cvut-team", type), "selected",
				Map.of("issues", "write"), null, NOW, NOW);
	}

	private Workspace workspaceOf(AppUser owner, GitHubInstallation installation) {
		return workspaces.save(Workspace.create("Team A", installation.getId(), null, null, owner.getId(), NOW));
	}

	@Test
	void aWorkspaceWithItsOwnerInstallationAndRepositoryIsStoredAndReadBack() {
		AppUser owner = users.save(AppUser.signedUp(5001, "ada", "Ada L.", "https://avatars/ada", NOW));
		GitHubInstallation installation = installations
				.save(GitHubInstallation.seen(githubInstallation(11, "Organization"), NOW));
		Workspace workspace = workspaces.save(Workspace.create("Team A", installation.getId(), "PVT_x", 3,
				owner.getId(), NOW));
		repos.save(WorkspaceRepo.connect(workspace.getId(), new RepoRef(4242, "cvut-team", "pm"), NOW));
		em.flush();
		em.clear();

		Workspace stored = em.find(Workspace.class, workspace.getId());
		assertThat(stored.getOwnerId()).isEqualTo(owner.getId());
		assertThat(stored.getProjectNodeId()).isEqualTo("PVT_x");
		assertThat(stored.getProjectNumber()).isEqualTo(3);
		GitHubInstallation storedInstallation = em.find(GitHubInstallation.class, installation.getId());
		assertThat(storedInstallation.getAccountType()).isEqualTo(AccountType.ORGANIZATION);
		assertThat(storedInstallation.isUsable()).isTrue();
		WorkspaceRepo storedRepo = em
				.createQuery("select r from WorkspaceRepo r where r.workspaceId = :id", WorkspaceRepo.class)
				.setParameter("id", workspace.getId()).getSingleResult();
		assertThat(storedRepo.toRepoRef()).isEqualTo(new RepoRef(4242, "cvut-team", "pm"));
		assertThat(storedRepo.getLabelsConfirmedAt()).isNull();
	}

	@Test
	void aRepositoryCanBeInOnlyOneWorkspace() {
		AppUser owner = users.save(AppUser.signedUp(5001, "ada", null, null, NOW));
		GitHubInstallation installation = installations
				.save(GitHubInstallation.seen(githubInstallation(11, "User"), NOW));
		Workspace first = workspaceOf(owner, installation);
		Workspace second = workspaceOf(owner, installation);
		repos.save(WorkspaceRepo.connect(first.getId(), new RepoRef(4242, "ada", "pm"), NOW));
		em.flush();

		assertThatThrownBy(() -> jdbc.update("""
				insert into workspace_repository (id, workspace_id, github_repo_id, owner, name, added_at)
				values (?, ?, 4242, 'ada', 'renamed', now())""", UUID.randomUUID(), second.getId()))
				.isInstanceOf(DataIntegrityViolationException.class);
	}

	@Test
	void anInstallationAndAUserAreStoredOnlyOnce() {
		installations.save(GitHubInstallation.seen(githubInstallation(11, "User"), NOW));
		users.save(AppUser.signedUp(5001, "ada", null, null, NOW));
		em.flush();

		assertThatThrownBy(() -> jdbc.update("""
				insert into github_installation (id, github_installation_id, account_github_id, account_login,
				    account_type, created_at, updated_at) values (?, 11, 1, 'x', 'USER', now(), now())""",
				UUID.randomUUID())).isInstanceOf(DataIntegrityViolationException.class);
	}

	@Test
	void aRunNeedsARealWorkspaceAndARealUser() {
		UUID workspace = UUID.randomUUID();
		TenantFixtures.workspace(jdbc, workspace);
		String insert = """
				insert into agent_run (id, workspace_id, triggered_by, agent, trigger_source, status, started_at, model)
				values (?, ?, ?, 'triage', 'MANUAL', 'RUNNING', now(), 'm')""";

		assertThat(jdbc.update(insert, UUID.randomUUID(), workspace, null)).isEqualTo(1);
		assertThatThrownBy(() -> jdbc.update(insert, UUID.randomUUID(), UUID.randomUUID(), null))
				.as("unknown workspace").isInstanceOf(DataIntegrityViolationException.class);
	}

	@Test
	void aBoardNeedsBothItsNodeIdAndItsNumber() {
		AppUser owner = users.save(AppUser.signedUp(5001, "ada", null, null, NOW));
		GitHubInstallation installation = installations
				.save(GitHubInstallation.seen(githubInstallation(11, "Organization"), NOW));
		workspaces.save(Workspace.create("half a board", installation.getId(), "PVT_x", null, owner.getId(), NOW));

		assertThatThrownBy(() -> em.flush()).hasMessageContaining("workspace_project_complete");
	}
}
