package cz.cvut.pmassistant.agent.quota;

import java.time.Clock;
import java.time.Duration;
import java.time.Instant;
import java.util.Map;

import org.springframework.http.HttpStatus;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;

import cz.cvut.pmassistant.agent.persistence.AgentRunRepository;
import cz.cvut.pmassistant.api.ApiException;
import cz.cvut.pmassistant.audit.AuditEvent;
import cz.cvut.pmassistant.audit.AuditEventType;
import cz.cvut.pmassistant.audit.AuditLog;
import cz.cvut.pmassistant.config.AppProperties;
import cz.cvut.pmassistant.tenant.WorkspaceRef;
import cz.cvut.pmassistant.tenant.persistence.GitHubInstallation;
import cz.cvut.pmassistant.tenant.persistence.GitHubInstallationRepository;

/**
 * Decides whether a workspace may start another agent run. All workspaces share one LLM key, so one team lead
 * must not be able to use up the budget of the others: a workspace has a daily token limit and a limit on runs
 * in progress, and a workspace whose GitHub installation is gone cannot run at all. A refusal says why and is
 * written to the audit log.
 */
@Service
public class RunQuotaService {

	/** Why a run is refused, and the status of the answer: 409 when the installation is gone, 429 for a limit. */
	public enum Rejection {
		/** The installation was removed or suspended on GitHub. */
		INSTALLATION_UNAVAILABLE(HttpStatus.CONFLICT),
		/** The workspace already has the most runs it may have in progress. */
		TOO_MANY_RUNS(HttpStatus.TOO_MANY_REQUESTS),
		/** The runs of the last 24 hours have used the daily token limit. */
		DAILY_TOKEN_QUOTA_EXCEEDED(HttpStatus.TOO_MANY_REQUESTS);

		private final HttpStatus status;

		Rejection(HttpStatus status) {
			this.status = status;
		}
	}

	/** The outcome of a check; {@code rejection} is null when the run may start. */
	public record Decision(Rejection rejection, String detail) {

		static final Decision ALLOWED = new Decision(null, null);

		public boolean allowed() {
			return rejection == null;
		}

		/** @throws ApiException with the status of the rejection and the reason, if the run may not start */
		public void throwIfRejected() {
			if (rejection != null) {
				throw new ApiException(rejection.status, detail).with("reason", rejection.name());
			}
		}
	}

	private static final Duration QUOTA_WINDOW = Duration.ofHours(24);

	private final AgentRunRepository runs;
	private final GitHubInstallationRepository installations;
	private final AuditLog audit;
	private final AppProperties.Defaults limits;
	private final Clock clock;

	RunQuotaService(AgentRunRepository runs, GitHubInstallationRepository installations, AuditLog audit,
			AppProperties properties, Clock clock) {
		this.runs = runs;
		this.installations = installations;
		this.audit = audit;
		this.limits = properties.defaults();
		this.clock = clock;
	}

	/**
	 * @param actor who asks to start the run: a login, or {@code system} for a run nobody asked for
	 */
	@Transactional
	public Decision checkCanStart(WorkspaceRef workspace, String actor) {
		Decision decision = decide(workspace);
		if (!decision.allowed()) {
			audit.record(AuditEvent.of(AuditEventType.RUN_REJECTED, workspace.workspaceId(), actor,
					Map.of("reason", decision.rejection().name(), "detail", decision.detail())));
		}
		return decision;
	}

	private Decision decide(WorkspaceRef workspace) {
		boolean usable = installations.findByGithubInstallationId(workspace.installationId())
				.map(GitHubInstallation::isUsable).orElse(false);
		if (!usable) {
			return new Decision(Rejection.INSTALLATION_UNAVAILABLE,
					"The GitHub installation of this workspace was removed or suspended");
		}
		Instant now = clock.instant();
		long running = runs.countInProgressSince(workspace.workspaceId(), now.minus(limits.staleRunAfter()));
		if (running >= limits.maxConcurrentRuns()) {
			return new Decision(Rejection.TOO_MANY_RUNS,
					running + " runs are already in progress (limit " + limits.maxConcurrentRuns() + ")");
		}
		long used = runs.sumTokensSince(workspace.workspaceId(), now.minus(QUOTA_WINDOW));
		if (used >= limits.dailyTokenQuota()) {
			return new Decision(Rejection.DAILY_TOKEN_QUOTA_EXCEEDED, "The daily limit of "
					+ limits.dailyTokenQuota() + " tokens is used up (" + used + " in the last 24 hours)");
		}
		return Decision.ALLOWED;
	}
}
