package cz.cvut.pmassistant.tenant.dev;

import java.io.IOException;
import java.io.Reader;
import java.nio.file.Files;
import java.time.Clock;
import java.time.Instant;
import java.util.List;
import java.util.Map;
import java.util.UUID;

import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.context.annotation.Lazy;
import org.springframework.stereotype.Component;
import org.springframework.transaction.annotation.Transactional;
import org.yaml.snakeyaml.Yaml;

import cz.cvut.pmassistant.github.GitHubClients;
import cz.cvut.pmassistant.github.model.Installation;
import cz.cvut.pmassistant.github.model.RepoRef;
import cz.cvut.pmassistant.github.model.Repository;
import cz.cvut.pmassistant.tenant.CurrentUser;
import cz.cvut.pmassistant.tenant.InstallationService;
import cz.cvut.pmassistant.tenant.UserAccounts;
import cz.cvut.pmassistant.tenant.labels.LabelRole;
import cz.cvut.pmassistant.tenant.labels.LabelSyncService;
import cz.cvut.pmassistant.tenant.labels.RepositoryLabel;
import cz.cvut.pmassistant.tenant.labels.RepositoryLabelRepository;
import cz.cvut.pmassistant.tenant.labels.RoleSource;
import cz.cvut.pmassistant.tenant.persistence.GitHubInstallation;
import cz.cvut.pmassistant.tenant.persistence.Workspace;
import cz.cvut.pmassistant.tenant.persistence.WorkspaceRepo;
import cz.cvut.pmassistant.tenant.persistence.WorkspaceRepoRepository;
import cz.cvut.pmassistant.tenant.persistence.WorkspaceRepository;

/**
 * Sets up a workspace for the test repository, so that nobody has to click through the onboarding again after
 * the database is reset: the team lead, the installation, the workspace, the labels and their roles. Running it
 * again changes nothing that is already there, and it never overwrites roles that a person has set.
 * <p>
 * The class does nothing by itself; only {@link DevBootstrap}, which exists in the {@code dev} profile only,
 * calls it.
 */
@Component
public class DevWorkspaceSeeder {

	private static final Logger log = LoggerFactory.getLogger(DevWorkspaceSeeder.class);

	private final UserAccounts accounts;
	private final InstallationService installationService;
	private final WorkspaceRepository workspaces;
	private final WorkspaceRepoRepository repos;
	private final RepositoryLabelRepository labels;
	private final LabelSyncService labelSync;
	private final GitHubClients clients;
	private final Clock clock;

	DevWorkspaceSeeder(UserAccounts accounts, InstallationService installationService, WorkspaceRepository workspaces,
			WorkspaceRepoRepository repos, RepositoryLabelRepository labels, LabelSyncService labelSync,
			@Lazy GitHubClients clients, Clock clock) {
		this.accounts = accounts;
		this.installationService = installationService;
		this.workspaces = workspaces;
		this.repos = repos;
		this.labels = labels;
		this.labelSync = labelSync;
		this.clients = clients;
		this.clock = clock;
	}

	/**
	 * @return the id of the workspace that holds the repository
	 * @throws IllegalStateException if the App is not installed with the given id, or the roles file is wrong
	 */
	@Transactional
	UUID seed(DevSettings settings) {
		Instant now = clock.instant();
		CurrentUser user = accounts.signIn(settings.userGithubId(), settings.userLogin(), null, null);
		Installation visible = clients.appClient().listInstallations().stream()
				.filter(installation -> installation.id() == settings.installationId()).findFirst()
				.orElseThrow(() -> new IllegalStateException(
						"The App is not installed with id " + settings.installationId()));
		GitHubInstallation installation = installationService.acceptFromSetup(settings.installationId(),
				List.of(visible));

		Repository found = clients.readerFor(settings.installationId()).getRepository(settings.owner(),
				settings.repo());
		RepoRef ref = new RepoRef(found.id(), found.owner().login(), found.name());
		WorkspaceRepo repo = repos.findByGithubRepoIdIn(List.of(ref.githubRepoId())).stream().findFirst()
				.orElse(null);
		if (repo == null) {
			Workspace workspace = workspaces.save(Workspace.create("Dev workspace: " + ref.fullName(),
					installation.getId(), null, null, user.appUserId(), now));
			repo = repos.save(WorkspaceRepo.connect(workspace.getId(), ref, now));
			log.info("Dev bootstrap created workspace {} for {}", workspace.getId(), ref.fullName());
		}

		labelSync.sync(settings.installationId(), repo);
		seedRoles(repo, settings, now);
		return repo.getWorkspaceId();
	}

	@SuppressWarnings("unchecked")
	private void seedRoles(WorkspaceRepo repo, DevSettings settings, Instant now) {
		if (!Files.isReadable(settings.labelRolesFile())) {
			log.info("No label roles file at {}: the labels of {} stay unconfirmed", settings.labelRolesFile(),
					repo.toRepoRef().fullName());
			return;
		}
		Map<String, Object> file;
		try (Reader reader = Files.newBufferedReader(settings.labelRolesFile())) {
			file = new Yaml().load(reader);
		}
		catch (IOException e) {
			throw new IllegalStateException("Cannot read " + settings.labelRolesFile() + ": " + e.getMessage(), e);
		}
		Map<String, Map<String, Object>> wanted = file == null ? Map.of()
				: (Map<String, Map<String, Object>>) file.getOrDefault("labels", Map.of());

		for (RepositoryLabel label : labels.findByWorkspaceRepositoryId(repo.getId())) {
			Map<String, Object> entry = wanted.get(label.getName());
			boolean mayChange = label.getRole() == null || label.getRoleSource() == RoleSource.DEV_SEED;
			if (entry == null || label.isRemoved() || !mayChange) {
				continue;
			}
			LabelRole role = LabelRole.valueOf(String.valueOf(entry.get("role")).toUpperCase());
			Integer rank = entry.get("rank") == null ? null : ((Number) entry.get("rank")).intValue();
			if (role == LabelRole.PRIORITY && rank == null) {
				throw new IllegalStateException("The priority label '" + label.getName() + "' needs a rank in "
						+ settings.labelRolesFile());
			}
			String definition = entry.get("definition") == null ? null : String.valueOf(entry.get("definition"));
			if (definition == null && (role == LabelRole.CATEGORY || role == LabelRole.PRIORITY)) {
				definition = label.getDescription();
			}
			label.assign(role, RoleSource.DEV_SEED, definition, role == LabelRole.PRIORITY ? rank : null);
			labels.save(label);
		}
		if (repo.getLabelsConfirmedAt() == null) {
			repo.confirmLabels(now);
			repos.save(repo);
		}
	}
}
