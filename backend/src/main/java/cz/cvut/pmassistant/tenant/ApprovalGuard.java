package cz.cvut.pmassistant.tenant;

import java.time.Clock;
import java.time.Duration;
import java.time.Instant;
import java.util.Map;
import java.util.concurrent.ConcurrentHashMap;

import org.springframework.context.annotation.Lazy;
import org.springframework.stereotype.Component;

import cz.cvut.pmassistant.github.GitHubClients;
import cz.cvut.pmassistant.github.http.GitHubApiException;
import cz.cvut.pmassistant.github.model.CollaboratorPermission;
import cz.cvut.pmassistant.github.model.RepoRef;
import cz.cvut.pmassistant.github.model.RepoRole;

/**
 * The second check before a suggestion is approved (defense in depth, NFR4): owning the workspace is not enough,
 * the user must also hold at least the {@code triage} role on the repository in GitHub <em>now</em>. Triage is
 * the weakest GitHub role that may change labels and assignees. So a person who was removed from the team on
 * GitHub can no longer approve, even though the workspace is still theirs.
 * <p>
 * The answer is read with the installation's token and kept for five minutes, but only when it allows: losing
 * access takes effect within five minutes, and getting access works at once.
 */
@Component
public class ApprovalGuard {

	static final Duration CACHE_TIME = Duration.ofMinutes(5);
	static final RepoRole REQUIRED = RepoRole.TRIAGE;

	/** Why approval is refused. */
	public enum Denial {
		/** The repository is not part of the workspace. */
		REPOSITORY_NOT_IN_WORKSPACE,
		/** GitHub knows the user as no collaborator of the repository. */
		NOT_A_COLLABORATOR,
		/** The user's role on the repository is weaker than triage. */
		INSUFFICIENT_PERMISSION
	}

	/** The outcome of a check; {@code denial} is null when approval is allowed. */
	public record Decision(Denial denial) {

		static final Decision ALLOWED = new Decision(null);

		public boolean allowed() {
			return denial == null;
		}
	}

	private record Key(long githubUserId, long githubRepoId) {
	}

	private final GitHubClients clients;
	private final Clock clock;
	private final Map<Key, Instant> allowedUntil = new ConcurrentHashMap<>();

	ApprovalGuard(@Lazy GitHubClients clients, Clock clock) {
		this.clients = clients;
		this.clock = clock;
	}

	/**
	 * @throws GitHubApiException if GitHub cannot answer (not a denial, and not remembered)
	 */
	public Decision check(WorkspaceRef workspace, CurrentUser user, RepoRef repo) {
		if (!workspace.containsRepo(repo)) {
			return new Decision(Denial.REPOSITORY_NOT_IN_WORKSPACE);
		}
		Key key = new Key(user.githubUserId(), repo.githubRepoId());
		Instant until = allowedUntil.get(key);
		if (until != null && clock.instant().isBefore(until)) {
			return Decision.ALLOWED;
		}
		allowedUntil.remove(key);

		CollaboratorPermission permission;
		try {
			permission = clients.readerFor(workspace.installationId()).getCollaboratorPermission(repo, user.login());
		}
		catch (GitHubApiException.NotFound e) {
			return new Decision(Denial.NOT_A_COLLABORATOR);
		}
		if (!permission.hasAtLeast(REQUIRED)) {
			return new Decision(Denial.INSUFFICIENT_PERMISSION);
		}
		allowedUntil.put(key, clock.instant().plus(CACHE_TIME));
		return Decision.ALLOWED;
	}
}
