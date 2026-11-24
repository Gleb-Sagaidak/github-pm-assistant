package cz.cvut.pmassistant.tenant.labels;

import java.time.Clock;
import java.time.Instant;
import java.util.HashMap;
import java.util.List;
import java.util.Map;
import java.util.Set;
import java.util.UUID;
import java.util.stream.Collectors;

import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.context.annotation.Lazy;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Propagation;
import org.springframework.transaction.annotation.Transactional;
import org.springframework.transaction.event.TransactionPhase;
import org.springframework.transaction.event.TransactionalEventListener;

import cz.cvut.pmassistant.github.GitHubClients;
import cz.cvut.pmassistant.github.http.GitHubApiException;
import cz.cvut.pmassistant.github.model.Label;
import cz.cvut.pmassistant.tenant.RepositoryNotFoundException;
import cz.cvut.pmassistant.tenant.WorkspaceCreated;
import cz.cvut.pmassistant.tenant.WorkspaceRef;
import cz.cvut.pmassistant.tenant.persistence.WorkspaceRepo;
import cz.cvut.pmassistant.tenant.persistence.WorkspaceRepoRepository;

/**
 * Keeps the stored labels of a connected repository in step with GitHub. Matching is by GitHub's numeric label
 * id: a rename updates the name, a label that disappeared is marked removed, and a new label arrives without a
 * role. Running it twice in a row changes nothing.
 */
@Service
public class LabelSyncService {

	private static final Logger log = LoggerFactory.getLogger(LabelSyncService.class);

	/** What one synchronization changed. */
	public record SyncResult(int added, int updated, int removed) {
	}

	private final WorkspaceRepoRepository repos;
	private final RepositoryLabelRepository labels;
	private final GitHubClients clients;
	private final Clock clock;

	LabelSyncService(WorkspaceRepoRepository repos, RepositoryLabelRepository labels, @Lazy GitHubClients clients,
			Clock clock) {
		this.repos = repos;
		this.labels = labels;
		this.clients = clients;
		this.clock = clock;
	}

	/**
	 * Synchronizes one repository of the workspace.
	 *
	 * @throws RepositoryNotFoundException if the repository is not connected to this workspace
	 */
	@Transactional
	public SyncResult syncRepository(WorkspaceRef workspace, UUID repositoryId) {
		WorkspaceRepo repo = repos.findByWorkspaceId(workspace.workspaceId()).stream()
				.filter(candidate -> candidate.getId().equals(repositoryId)).findFirst()
				.orElseThrow(() -> new RepositoryNotFoundException(repositoryId));
		return sync(workspace.installationId(), repo);
	}

	/** Loads the labels of the repository from GitHub with the installation's token and stores them. */
	@Transactional
	public SyncResult sync(long installationId, WorkspaceRepo repo) {
		List<Label> fromGitHub = clients.readerFor(installationId).listLabels(repo.toRepoRef());
		Instant now = clock.instant();
		Map<Long, RepositoryLabel> stored = new HashMap<>();
		for (RepositoryLabel label : labels.findByWorkspaceRepositoryId(repo.getId())) {
			stored.put(label.getGithubLabelId(), label);
		}

		int added = 0;
		int updated = 0;
		for (Label label : fromGitHub) {
			RepositoryLabel known = stored.get(label.id());
			if (known == null) {
				labels.save(RepositoryLabel.seen(repo.getId(), label, now));
				added++;
			}
			else if (known.refresh(label, now)) {
				updated++;
			}
		}

		Set<Long> present = fromGitHub.stream().map(Label::id).collect(Collectors.toSet());
		int removed = 0;
		for (RepositoryLabel known : stored.values()) {
			if (!present.contains(known.getGithubLabelId()) && !known.isRemoved()) {
				known.markRemoved(now);
				removed++;
			}
		}

		repo.markLabelsSynced(now);
		repos.save(repo);
		return new SyncResult(added, updated, removed);
	}

	/** Loads the labels of a new workspace once its creation is committed. */
	@TransactionalEventListener(phase = TransactionPhase.AFTER_COMMIT)
	@Transactional(propagation = Propagation.REQUIRES_NEW)
	void onWorkspaceCreated(WorkspaceCreated event) {
		syncAll(event.installationId(), event.workspaceId());
	}

	/**
	 * Synchronizes every repository of a workspace. A GitHub failure for one repository does not stop the others
	 * and does not undo the workspace: the team lead can synchronize that repository again with the button.
	 */
	void syncAll(long installationId, UUID workspaceId) {
		for (WorkspaceRepo repo : repos.findByWorkspaceId(workspaceId)) {
			try {
				sync(installationId, repo);
			}
			catch (GitHubApiException e) {
				log.warn("Could not load the labels of {} for workspace {}: {}", repo.toRepoRef().fullName(),
						workspaceId, e.getMessage());
			}
		}
	}
}
