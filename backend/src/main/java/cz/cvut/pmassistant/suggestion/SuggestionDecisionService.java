package cz.cvut.pmassistant.suggestion;

import java.time.Clock;
import java.util.LinkedHashMap;
import java.util.Map;
import java.util.UUID;

import org.springframework.context.ApplicationEventPublisher;
import org.springframework.http.HttpStatus;
import org.springframework.stereotype.Service;
import org.springframework.transaction.PlatformTransactionManager;
import org.springframework.transaction.support.TransactionTemplate;

import cz.cvut.pmassistant.api.ApiException;
import cz.cvut.pmassistant.audit.AuditEvent;
import cz.cvut.pmassistant.audit.AuditEventType;
import cz.cvut.pmassistant.audit.AuditLog;
import cz.cvut.pmassistant.github.http.GitHubApiException;
import cz.cvut.pmassistant.github.model.RepoRef;
import cz.cvut.pmassistant.suggestion.persistence.Decision;
import cz.cvut.pmassistant.suggestion.persistence.DecisionRepository;
import cz.cvut.pmassistant.suggestion.persistence.Suggestion;
import cz.cvut.pmassistant.suggestion.persistence.SuggestionRepository;
import cz.cvut.pmassistant.tenant.ApprovalGuard;
import cz.cvut.pmassistant.tenant.CurrentUser;
import cz.cvut.pmassistant.tenant.WorkspaceRef;

/**
 * A person's decision on a suggestion: approve or reject. Three things stand between a decision and a change in
 * GitHub, in this order:
 * <ol>
 * <li>the person must own the workspace (the web layer) and hold at least the {@code triage} role on the
 * repository in GitHub now ({@link ApprovalGuard}); a refusal is on record as {@code DECISION_DENIED};</li>
 * <li>the suggestion must still be {@code PENDING}: the status moves with one conditional update, so of two
 * decisions at the same moment exactly one wins and the other is answered with 409;</li>
 * <li>the decision, its audit event and, for an approval, the {@link SuggestionApproved} event are one
 * transaction, so an approval nobody recorded cannot be carried out.</li>
 * </ol>
 * GitHub is asked about the person's role before the transaction opens, so no database connection waits for it.
 */
@Service
public class SuggestionDecisionService {

	private final SuggestionRepository suggestions;
	private final DecisionRepository decisions;
	private final ApprovalGuard guard;
	private final AuditLog audit;
	private final ApplicationEventPublisher events;
	private final TransactionTemplate transaction;
	private final Clock clock;

	SuggestionDecisionService(SuggestionRepository suggestions, DecisionRepository decisions, ApprovalGuard guard,
			AuditLog audit, ApplicationEventPublisher events, PlatformTransactionManager transactionManager,
			Clock clock) {
		this.suggestions = suggestions;
		this.decisions = decisions;
		this.guard = guard;
		this.audit = audit;
		this.events = events;
		this.transaction = new TransactionTemplate(transactionManager);
		this.clock = clock;
	}

	/**
	 * Approves a suggestion; carrying it out is another step, started by the {@link SuggestionApproved} event after
	 * the decision is committed.
	 *
	 * @param comment why, or null
	 * @throws ApiException       404 if there is no such suggestion in the workspace, 403 if the person may not decide
	 *                            on it, 409 if it is no longer pending
	 * @throws GitHubApiException if GitHub could not say what the person may do
	 */
	public void approve(WorkspaceRef workspace, CurrentUser user, UUID suggestionId, String comment) {
		decide(workspace, user, suggestionId, comment, Decision.Outcome.APPROVED);
	}

	/** Rejects a suggestion. The same refusals apply as for {@link #approve}. */
	public void reject(WorkspaceRef workspace, CurrentUser user, UUID suggestionId, String comment) {
		decide(workspace, user, suggestionId, comment, Decision.Outcome.REJECTED);
	}

	private void decide(WorkspaceRef workspace, CurrentUser user, UUID suggestionId, String comment,
			Decision.Outcome outcome) {
		Suggestion suggestion = suggestions.findByIdAndWorkspaceId(suggestionId, workspace.workspaceId())
				.orElseThrow(() -> ApiException.notFound("Suggestion " + suggestionId + " not found in this workspace"));
		ApprovalGuard.Denial denial = denial(workspace, user, suggestion);
		if (denial != null) {
			refuse(workspace, user, suggestion, outcome, denial);
		}
		transaction.executeWithoutResult(status -> store(workspace, user, suggestion, comment, outcome));
	}

	/** Why the person may not decide on the suggestion; null if they may. */
	private ApprovalGuard.Denial denial(WorkspaceRef workspace, CurrentUser user, Suggestion suggestion) {
		RepoRef repo = workspace.repos().stream().filter(known -> known.githubRepoId() == suggestion.getGithubRepoId())
				.findFirst().orElse(null);
		if (repo == null) {
			return ApprovalGuard.Denial.REPOSITORY_NOT_IN_WORKSPACE;
		}
		return guard.check(workspace, user, repo).denial();
	}

	/** Puts the refusal on record, in a transaction of its own, and answers 403. */
	private void refuse(WorkspaceRef workspace, CurrentUser user, Suggestion suggestion, Decision.Outcome outcome,
			ApprovalGuard.Denial denial) {
		Map<String, Object> payload = new LinkedHashMap<>();
		payload.put("attempted", outcome.name());
		payload.put("reason", denial.name());
		transaction.executeWithoutResult(status -> audit.record(new AuditEvent(workspace.workspaceId(),
				AuditEventType.DECISION_DENIED, user.login(), suggestion.getRunId(), suggestion.getId(),
				suggestion.getIssueNumber(), payload)));
		throw new ApiException(HttpStatus.FORBIDDEN,
				"You need at least the triage role on the repository in GitHub to decide on this suggestion")
				.with("reason", denial.name());
	}

	private void store(WorkspaceRef workspace, CurrentUser user, Suggestion suggestion, String comment,
			Decision.Outcome outcome) {
		boolean approved = outcome == Decision.Outcome.APPROVED;
		SuggestionStatus to = approved ? SuggestionStatus.APPROVED : SuggestionStatus.REJECTED;
		var now = clock.instant();
		int changed = suggestions.decide(suggestion.getId(), workspace.workspaceId(), SuggestionStatus.PENDING, to, now);
		if (changed == 0) {
			SuggestionStatus current = suggestions.findByIdAndWorkspaceId(suggestion.getId(), workspace.workspaceId())
					.map(Suggestion::getStatus).orElse(null);
			throw new ApiException(HttpStatus.CONFLICT, "The suggestion is " + current + ", only a pending one can be decided")
					.with("status", String.valueOf(current));
		}
		decisions.save(Decision.of(suggestion.getId(), outcome, user.login(), now, comment));
		Map<String, Object> payload = new LinkedHashMap<>();
		payload.put("comment", comment);
		audit.record(new AuditEvent(workspace.workspaceId(),
				approved ? AuditEventType.DECISION_APPROVED : AuditEventType.DECISION_REJECTED, user.login(),
				suggestion.getRunId(), suggestion.getId(), suggestion.getIssueNumber(), payload));
		if (approved) {
			events.publishEvent(new SuggestionApproved(suggestion.getId(), workspace));
		}
	}
}
