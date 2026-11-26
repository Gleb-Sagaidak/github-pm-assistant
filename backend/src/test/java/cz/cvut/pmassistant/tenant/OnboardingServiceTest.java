package cz.cvut.pmassistant.tenant;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;
import static org.mockito.ArgumentMatchers.anyLong;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.never;
import static org.mockito.Mockito.verify;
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
import org.springframework.test.context.bean.override.mockito.MockitoBean;

import cz.cvut.pmassistant.agent.persistence.PostgresTestConfig;
import cz.cvut.pmassistant.api.ApiException;
import cz.cvut.pmassistant.github.GitHubClients;
import cz.cvut.pmassistant.github.GitHubProjectsReader;
import cz.cvut.pmassistant.github.GitHubUserClient;
import cz.cvut.pmassistant.github.http.GitHubApiException;
import cz.cvut.pmassistant.github.model.Installation;
import cz.cvut.pmassistant.github.model.ProjectSummary;
import cz.cvut.pmassistant.github.model.RepoRef;
import cz.cvut.pmassistant.github.model.Repository;
import cz.cvut.pmassistant.github.model.User;
import cz.cvut.pmassistant.tenant.OnboardingService.ProjectChoices;
import cz.cvut.pmassistant.tenant.OnboardingService.RepositoryChoice;
import cz.cvut.pmassistant.tenant.OnboardingService.Unavailable;
import cz.cvut.pmassistant.tenant.persistence.AppUser;
import cz.cvut.pmassistant.tenant.persistence.AppUserRepository;
import cz.cvut.pmassistant.tenant.persistence.GitHubInstallation;
import cz.cvut.pmassistant.tenant.persistence.GitHubInstallationRepository;
import cz.cvut.pmassistant.tenant.persistence.Workspace;
import cz.cvut.pmassistant.tenant.persistence.WorkspaceRepo;
import cz.cvut.pmassistant.tenant.persistence.WorkspaceRepoRepository;
import cz.cvut.pmassistant.tenant.persistence.WorkspaceRepository;

import jakarta.persistence.EntityManager;

/** The onboarding lists show what the user sees, mark what cannot be chosen and say why. */
@DataJpaTest
@AutoConfigureTestDatabase(replace = AutoConfigureTestDatabase.Replace.NONE)
@Import({ PostgresTestConfig.class, OnboardingService.class })
class OnboardingServiceTest {

	private static final Instant NOW = PostgresTestConfig.NOW;
	private static final User OWNER = new User(777, "cvut-team", null);

	@Autowired
	OnboardingService onboarding;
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
	@MockitoBean
	GitHubClients clients;

	private final GitHubUserClient user = mock(GitHubUserClient.class);
	private final GitHubProjectsReader boards = mock(GitHubProjectsReader.class);

	@BeforeEach
	void userSeesTwoInstallations() {
		when(user.listInstallations()).thenReturn(List.of(installation(11, "cvut-team", "Organization"),
				installation(12, "ada", "User")));
		when(clients.projectsReaderFor(anyLong())).thenReturn(boards);
	}

	private static Installation installation(long id, String login, String type) {
		return new Installation(id, new Installation.Account(id * 10, login, type), "selected", Map.of(), null, NOW,
				NOW);
	}

	private static Repository repo(long id, String name, boolean maintain) {
		return new Repository(id, name, "cvut-team/" + name, OWNER, false,
				new Repository.Permissions(false, maintain, true, true, true));
	}

	/** Puts repository 4243 into a workspace of somebody else. */
	private void repoTaken() {
		AppUser other = users.save(AppUser.signedUp(6001, "bob", null, null, NOW));
		GitHubInstallation inst = installations.save(GitHubInstallation.seen(installation(99, "bob-org", "Organization"), NOW));
		Workspace workspace = workspaces.save(Workspace.create("Bob", inst.getId(), null, null, other.getId(), NOW));
		repos.save(WorkspaceRepo.connect(workspace.getId(), new RepoRef(4243, "cvut-team", "taken"), NOW));
		em.flush();
	}

	@Test
	void repositoriesAreMarkedWhenTheyCannotBeChosen() {
		repoTaken();
		when(user.listInstallationRepositories(11)).thenReturn(
				List.of(repo(4242, "free", true), repo(4243, "taken", true), repo(4244, "read-only", false)));

		List<RepositoryChoice> choices = onboarding.repositories(user, 11);

		assertThat(choices).extracting(RepositoryChoice::name).containsExactly("free", "taken", "read-only");
		assertThat(choices).extracting(RepositoryChoice::unavailable).containsExactly(null,
				Unavailable.ALREADY_IN_A_WORKSPACE, Unavailable.NEEDS_MAINTAIN_ROLE);
		assertThat(choices).extracting(RepositoryChoice::selectable).containsExactly(true, false, false);
		assertThat(choices.get(0).owner()).isEqualTo("cvut-team");
	}

	@Test
	void anInstallationOfSomeoneElseListsNothing() {
		assertThatThrownBy(() -> onboarding.repositories(user, 99)).isInstanceOf(ApiException.class)
				.hasFieldOrPropertyWithValue("statusCode", HttpStatus.FORBIDDEN);
		assertThatThrownBy(() -> onboarding.projects(user, 99)).isInstanceOf(ApiException.class)
				.hasFieldOrPropertyWithValue("statusCode", HttpStatus.FORBIDDEN);

		verify(user, never()).listInstallationRepositories(anyLong());
	}

	@Test
	void anOrganizationShowsItsBoards() {
		when(boards.listProjects("cvut-team")).thenReturn(List.of(new ProjectSummary("PVT_x", 3, "Sprint board")));

		ProjectChoices choices = onboarding.projects(user, 11);

		assertThat(choices.projects()).extracting(ProjectSummary::number).containsExactly(3);
		assertThat(choices.unavailableReason()).isNull();
	}

	@Test
	void aPersonalAccountHasNoBoardsAndGitHubIsNotAsked() {
		ProjectChoices choices = onboarding.projects(user, 12);

		assertThat(choices.projects()).isEmpty();
		assertThat(choices.unavailableReason()).isEqualTo("PERSONAL_ACCOUNT");
		verify(clients, never()).projectsReaderFor(anyLong());
	}

	@Test
	void aRefusalByGitHubGivesAnEmptyListWithAReason() {
		when(boards.listProjects("cvut-team")).thenThrow(new GitHubApiException.Forbidden("no permission", "POST",
				"/app/installations/11/access_tokens", "R1"));

		ProjectChoices choices = onboarding.projects(user, 11);

		assertThat(choices.projects()).isEmpty();
		assertThat(choices.unavailableReason()).isEqualTo("PROJECTS_NOT_AVAILABLE");
	}

	@Test
	void aTemporaryFailureIsNotHiddenBehindAnEmptyList() {
		when(boards.listProjects("cvut-team")).thenThrow(
				new GitHubApiException.Transient("down", "POST", "/graphql", 502, "R2", null));

		assertThatThrownBy(() -> onboarding.projects(user, 11)).isInstanceOf(GitHubApiException.Transient.class);
	}
}
