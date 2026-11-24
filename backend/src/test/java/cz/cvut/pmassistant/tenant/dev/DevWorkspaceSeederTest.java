package cz.cvut.pmassistant.tenant.dev;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;
import static org.mockito.ArgumentMatchers.anyLong;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.when;

import java.io.IOException;
import java.nio.file.Files;
import java.nio.file.Path;
import java.time.Instant;
import java.util.List;
import java.util.Map;
import java.util.UUID;

import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.io.TempDir;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.data.jpa.test.autoconfigure.DataJpaTest;
import org.springframework.boot.jdbc.test.autoconfigure.AutoConfigureTestDatabase;
import org.springframework.context.annotation.Import;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.test.context.bean.override.mockito.MockitoBean;

import cz.cvut.pmassistant.agent.persistence.PostgresTestConfig;
import cz.cvut.pmassistant.github.GitHubAppClient;
import cz.cvut.pmassistant.github.GitHubClients;
import cz.cvut.pmassistant.github.GitHubReader;
import cz.cvut.pmassistant.github.model.Installation;
import cz.cvut.pmassistant.github.model.Label;
import cz.cvut.pmassistant.github.model.RepoRef;
import cz.cvut.pmassistant.github.model.Repository;
import cz.cvut.pmassistant.github.model.User;
import cz.cvut.pmassistant.tenant.InstallationService;
import cz.cvut.pmassistant.tenant.UserAccounts;
import cz.cvut.pmassistant.tenant.labels.LabelRole;
import cz.cvut.pmassistant.tenant.labels.LabelSyncService;
import cz.cvut.pmassistant.tenant.labels.RepositoryLabel;
import cz.cvut.pmassistant.tenant.labels.RepositoryLabelRepository;
import cz.cvut.pmassistant.tenant.labels.RoleSource;
import cz.cvut.pmassistant.tenant.persistence.WorkspaceRepo;
import cz.cvut.pmassistant.tenant.persistence.WorkspaceRepoRepository;

import jakarta.persistence.EntityManager;

/** The dev workspace is created once, gets its labels and roles, and never loses what a person has set. */
@DataJpaTest
@AutoConfigureTestDatabase(replace = AutoConfigureTestDatabase.Replace.NONE)
@Import({ PostgresTestConfig.class, DevWorkspaceSeeder.class, UserAccounts.class, InstallationService.class,
		LabelSyncService.class })
class DevWorkspaceSeederTest {

	private static final RepoRef PM = new RepoRef(4242, "cvut-team", "pm");
	private static final Instant NOW = PostgresTestConfig.NOW;

	@Autowired
	DevWorkspaceSeeder seeder;
	@Autowired
	WorkspaceRepoRepository repos;
	@Autowired
	RepositoryLabelRepository labels;
	@Autowired
	EntityManager em;
	@Autowired
	JdbcTemplate jdbc;
	@MockitoBean
	GitHubClients clients;

	@TempDir
	Path dir;

	private final GitHubReader reader = mock(GitHubReader.class);

	@BeforeEach
	void theAppIsInstalledOnTheOrganizationOfTheTestRepository() {
		GitHubAppClient app = mock(GitHubAppClient.class);
		when(app.listInstallations()).thenReturn(List.of(new Installation(11,
				new Installation.Account(77, "cvut-team", "Organization"), "selected", Map.of(), null, NOW, NOW)));
		when(clients.appClient()).thenReturn(app);
		when(clients.readerFor(anyLong())).thenReturn(reader);
		when(reader.getRepository("cvut-team", "pm")).thenReturn(new Repository(4242, "pm", "cvut-team/pm",
				new User(777, "cvut-team", null), false, null));
		when(reader.listLabels(PM)).thenReturn(List.of(new Label(1, "bug", "d73a4a", "Something is broken"),
				new Label(2, "priority: high", "b60205", null), new Label(3, "wontfix", "ffffff", null),
				new Label(4, "needs-discussion", "ededed", null)));
	}

	private DevSettings settings() throws IOException {
		Path roles = dir.resolve("roles.yaml");
		Files.writeString(roles, """
				labels:
				  bug: {role: CATEGORY}
				  "priority: high": {role: PRIORITY, rank: 1}
				  wontfix: {role: IGNORE}
				""");
		return new DevSettings(5001, "ada", 11, "cvut-team", "pm", roles);
	}

	private int count(String table) {
		em.flush();
		return jdbc.queryForObject("select count(*) from " + table, Integer.class);
	}

	private List<RepositoryLabel> storedLabels() {
		em.flush();
		em.clear();
		WorkspaceRepo repo = repos.findByGithubRepoIdIn(List.of(4242L)).get(0);
		return labels.findByWorkspaceRepositoryId(repo.getId());
	}

	@Test
	void theTeamLeadTheInstallationTheWorkspaceAndTheLabelsAreCreated() throws IOException {
		UUID workspace = seeder.seed(settings());

		assertThat(count("app_user")).isEqualTo(1);
		assertThat(count("github_installation")).isEqualTo(1);
		assertThat(count("workspace")).isEqualTo(1);
		assertThat(jdbc.queryForObject("select name from workspace where id = ?", String.class, workspace))
				.isEqualTo("Dev workspace: cvut-team/pm");
		assertThat(storedLabels()).hasSize(4);
	}

	@Test
	void theRolesFromTheFileAreSeededAndConfirmed() throws IOException {
		seeder.seed(settings());

		List<RepositoryLabel> stored = storedLabels();
		RepositoryLabel bug = stored.stream().filter(label -> label.getName().equals("bug")).findFirst().orElseThrow();
		assertThat(bug.getRole()).isEqualTo(LabelRole.CATEGORY);
		assertThat(bug.getRoleSource()).isEqualTo(RoleSource.DEV_SEED);
		assertThat(bug.getDefinition()).as("from the description on GitHub").isEqualTo("Something is broken");
		RepositoryLabel high = stored.stream().filter(label -> label.getName().equals("priority: high")).findFirst()
				.orElseThrow();
		assertThat(high.getPriorityRank()).isEqualTo(1);
		assertThat(stored.stream().filter(label -> label.getName().equals("needs-discussion")).findFirst().orElseThrow()
				.getRole()).as("not listed, so no role").isNull();
		assertThat(repos.findByGithubRepoIdIn(List.of(4242L)).get(0).getLabelsConfirmedAt()).isEqualTo(NOW);
	}

	@Test
	void runningItAgainCreatesNothingNew() throws IOException {
		DevSettings settings = settings();
		UUID first = seeder.seed(settings);

		UUID second = seeder.seed(settings);

		assertThat(second).isEqualTo(first);
		assertThat(count("workspace")).isEqualTo(1);
		assertThat(count("workspace_repository")).isEqualTo(1);
		assertThat(count("repository_label")).isEqualTo(4);
		assertThat(count("app_user")).isEqualTo(1);
	}

	@Test
	void aRoleSetByAPersonIsNotOverwritten() throws IOException {
		DevSettings settings = settings();
		seeder.seed(settings);
		RepositoryLabel bug = storedLabels().stream().filter(label -> label.getName().equals("bug")).findFirst()
				.orElseThrow();
		bug.assign(LabelRole.TOPIC, RoleSource.USER, null, null);
		labels.save(bug);

		seeder.seed(settings);

		RepositoryLabel after = storedLabels().stream().filter(label -> label.getName().equals("bug")).findFirst()
				.orElseThrow();
		assertThat(after.getRole()).isEqualTo(LabelRole.TOPIC);
		assertThat(after.getRoleSource()).isEqualTo(RoleSource.USER);
	}

	@Test
	void withoutARolesFileTheLabelsAreLoadedButNotConfirmed() {
		seeder.seed(new DevSettings(5001, "ada", 11, "cvut-team", "pm", dir.resolve("missing.yaml")));

		assertThat(storedLabels()).hasSize(4).allMatch(label -> label.getRole() == null);
		assertThat(repos.findByGithubRepoIdIn(List.of(4242L)).get(0).getLabelsConfirmedAt()).isNull();
	}

	@Test
	void anInstallationTheAppDoesNotHaveIsReported() throws IOException {
		DevSettings settings = settings();
		DevSettings wrongInstallation = new DevSettings(settings.userGithubId(), settings.userLogin(), 99,
				settings.owner(), settings.repo(), settings.labelRolesFile());

		assertThatThrownBy(() -> seeder.seed(wrongInstallation)).isInstanceOf(IllegalStateException.class)
				.hasMessageContaining("not installed with id 99");
	}

	@Test
	void aPriorityWithoutARankInTheFileIsReported() throws IOException {
		Path roles = dir.resolve("bad.yaml");
		Files.writeString(roles, "labels:\n  \"priority: high\": {role: PRIORITY}\n");

		assertThatThrownBy(() -> seeder.seed(new DevSettings(5001, "ada", 11, "cvut-team", "pm", roles)))
				.isInstanceOf(IllegalStateException.class).hasMessageContaining("needs a rank");
	}
}
