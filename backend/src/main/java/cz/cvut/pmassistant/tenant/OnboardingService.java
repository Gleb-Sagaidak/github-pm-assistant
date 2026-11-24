package cz.cvut.pmassistant.tenant;

import java.util.List;
import java.util.Set;
import java.util.stream.Collectors;

import org.springframework.context.annotation.Lazy;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;

import com.fasterxml.jackson.annotation.JsonProperty;

import cz.cvut.pmassistant.github.GitHubClients;
import cz.cvut.pmassistant.github.GitHubUserClient;
import cz.cvut.pmassistant.github.http.GitHubApiException;
import cz.cvut.pmassistant.github.model.Installation;
import cz.cvut.pmassistant.github.model.ProjectSummary;
import cz.cvut.pmassistant.github.model.Repository;
import cz.cvut.pmassistant.tenant.persistence.WorkspaceRepo;
import cz.cvut.pmassistant.tenant.persistence.WorkspaceRepoRepository;

/**
 * What the team lead can pick from while creating a workspace: the repositories and the boards of one
 * installation. Everything is read with the user's own token, so the lists show only what this person sees.
 */
@Service
public class OnboardingService {

	/** Why a repository cannot be put into a workspace. */
	public enum Unavailable {
		/** The repository already belongs to a workspace (whose, is not revealed). */
		ALREADY_IN_A_WORKSPACE,
		/** The user needs the maintain role in the repository to connect it. */
		NEEDS_MAINTAIN_ROLE
	}

	/** One line of the "choose repositories" step; {@code unavailable} is null when it can be chosen. */
	public record RepositoryChoice(long id, String owner, String name, boolean isPrivate, Unavailable unavailable) {

		@JsonProperty("selectable")
		public boolean selectable() {
			return unavailable == null;
		}
	}

	/** The "choose a board" step; {@code unavailableReason} says why the list is empty when it is not by choice. */
	public record ProjectChoices(List<ProjectSummary> projects, String unavailableReason) {
	}

	private final WorkspaceRepoRepository repos;
	private final GitHubClients clients;

	OnboardingService(WorkspaceRepoRepository repos, @Lazy GitHubClients clients) {
		this.repos = repos;
		this.clients = clients;
	}

	/**
	 * @throws InstallationNotAccessibleException if the installation is not one of the user's
	 */
	@Transactional(readOnly = true)
	public List<RepositoryChoice> repositories(GitHubUserClient user, long installationId) {
		requireVisible(user, installationId);
		List<Repository> visible = user.listInstallationRepositories(installationId);
		Set<Long> taken = repos.findByGithubRepoIdIn(visible.stream().map(Repository::id).toList()).stream()
				.map(WorkspaceRepo::getGithubRepoId).collect(Collectors.toSet());
		return visible.stream().map(repo -> new RepositoryChoice(repo.id(), repo.owner().login(), repo.name(),
				repo.isPrivate(), unavailable(repo, taken))).toList();
	}

	/**
	 * Boards exist only on organizations: the App cannot see boards of a personal account. A refusal by GitHub
	 * (for example, the installation was not granted the Projects permission) gives an empty list with a reason
	 * instead of an error, because a workspace works without a board. Temporary failures are not hidden.
	 *
	 * @throws InstallationNotAccessibleException if the installation is not one of the user's
	 */
	public ProjectChoices projects(GitHubUserClient user, long installationId) {
		Installation installation = requireVisible(user, installationId);
		if (!installation.isOrganization()) {
			return new ProjectChoices(List.of(), "PERSONAL_ACCOUNT");
		}
		try {
			return new ProjectChoices(clients.projectsReaderFor(installationId)
					.listProjects(installation.account().login()), null);
		}
		catch (GitHubApiException e) {
			if (e instanceof GitHubApiException.Transient || e instanceof GitHubApiException.RateLimited
					|| e instanceof GitHubApiException.Unauthorized) {
				throw e;
			}
			return new ProjectChoices(List.of(), "PROJECTS_NOT_AVAILABLE");
		}
	}

	private static Unavailable unavailable(Repository repo, Set<Long> taken) {
		if (taken.contains(repo.id())) {
			return Unavailable.ALREADY_IN_A_WORKSPACE;
		}
		return repo.isMaintainedByUser() ? null : Unavailable.NEEDS_MAINTAIN_ROLE;
	}

	private static Installation requireVisible(GitHubUserClient user, long installationId) {
		return user.listInstallations().stream().filter(installation -> installation.id() == installationId)
				.findFirst().orElseThrow(() -> new InstallationNotAccessibleException(installationId));
	}
}
