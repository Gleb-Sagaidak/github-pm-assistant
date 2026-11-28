package cz.cvut.pmassistant.proposal;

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
import cz.cvut.pmassistant.proposal.persistence.Decision;
import cz.cvut.pmassistant.proposal.persistence.DecisionRepository;
import cz.cvut.pmassistant.proposal.persistence.Proposal;
import cz.cvut.pmassistant.proposal.persistence.ProposalRepository;
import cz.cvut.pmassistant.tenant.ApprovalGuard;
import cz.cvut.pmassistant.tenant.CurrentUser;
import cz.cvut.pmassistant.tenant.WorkspaceRef;

/**
 * A person's decision on a proposal: approve or reject. Three things stand between a decision and a change in
 * GitHub, in this order:
 * <ol>
 * <li>the person must own the workspace (the web layer) and hold at least the {@code triage} role on the
 * repository in GitHub now ({@link ApprovalGuard}); a refusal is on record as {@code DECISION_DENIED};</li>
 * <li>the proposal must still be {@code PENDING}: the status moves with one conditional update, so of two
 * decisions at the same moment exactly one wins and the other is answered with 409;</li>
 * <li>the decision, its audit event and, for an approval, the {@link ProposalApproved} event are one
 * transaction, so an approval nobody recorded cannot be carried out.</li>
 * </ol>
 * GitHub is asked about the person's role before the transaction opens, so no database connection waits for it.
 */
@Service
public class ProposalDecisionService {

	private final ProposalRepository proposals;
	private final DecisionRepository decisions;
	private final ApprovalGuard guard;
	private final AuditLog audit;
	private final ApplicationEventPublisher events;
	private final TransactionTemplate transaction;
	private final Clock clock;

	ProposalDecisionService(ProposalRepository proposals, DecisionRepository decisions, ApprovalGuard guard,
			AuditLog audit, ApplicationEventPublisher events, PlatformTransactionManager transactionManager,
			Clock clock) {
		this.proposals = proposals;
		this.decisions = decisions;
		this.guard = guard;
		this.audit = audit;
		this.events = events;
		this.transaction = new TransactionTemplate(transactionManager);
		this.clock = clock;
	}

	/**
	 * Approves a proposal; carrying it out is another step, started by the {@link ProposalApproved} event after
	 * the decision is committed.
	 *
	 * @param comment why, or null
	 * @throws ApiException       404 if there is no such proposal in the workspace, 403 if the person may not decide
	 *                            on it, 409 if it is no longer pending
	 * @throws GitHubApiException if GitHub could not say what the person may do
	 */
	public void approve(WorkspaceRef workspace, CurrentUser user, UUID proposalId, String comment) {
		decide(workspace, user, proposalId, comment, Decision.Outcome.APPROVED);
	}

	/** Rejects a proposal. The same refusals apply as for {@link #approve}. */
	public void reject(WorkspaceRef workspace, CurrentUser user, UUID proposalId, String comment) {
		decide(workspace, user, proposalId, comment, Decision.Outcome.REJECTED);
	}

	private void decide(WorkspaceRef workspace, CurrentUser user, UUID proposalId, String comment,
			Decision.Outcome outcome) {
		Proposal proposal = proposals.findByIdAndWorkspaceId(proposalId, workspace.workspaceId())
				.orElseThrow(() -> ApiException.notFound("Proposal " + proposalId + " not found in this workspace"));
		ApprovalGuard.Denial denial = denial(workspace, user, proposal);
		if (denial != null) {
			refuse(workspace, user, proposal, outcome, denial);
		}
		transaction.executeWithoutResult(status -> store(workspace, user, proposal, comment, outcome));
	}

	/** Why the person may not decide on the proposal; null if they may. */
	private ApprovalGuard.Denial denial(WorkspaceRef workspace, CurrentUser user, Proposal proposal) {
		RepoRef repo = workspace.repos().stream().filter(known -> known.githubRepoId() == proposal.getGithubRepoId())
				.findFirst().orElse(null);
		if (repo == null) {
			return ApprovalGuard.Denial.REPOSITORY_NOT_IN_WORKSPACE;
		}
		return guard.check(workspace, user, repo).denial();
	}

	/** Puts the refusal on record, in a transaction of its own, and answers 403. */
	private void refuse(WorkspaceRef workspace, CurrentUser user, Proposal proposal, Decision.Outcome outcome,
			ApprovalGuard.Denial denial) {
		Map<String, Object> payload = new LinkedHashMap<>();
		payload.put("attempted", outcome.name());
		payload.put("reason", denial.name());
		transaction.executeWithoutResult(status -> audit.record(new AuditEvent(workspace.workspaceId(),
				AuditEventType.DECISION_DENIED, user.login(), proposal.getRunId(), proposal.getId(),
				proposal.getIssueNumber(), payload)));
		throw new ApiException(HttpStatus.FORBIDDEN,
				"You need at least the triage role on the repository in GitHub to decide on this proposal")
				.with("reason", denial.name());
	}

	private void store(WorkspaceRef workspace, CurrentUser user, Proposal proposal, String comment,
			Decision.Outcome outcome) {
		boolean approved = outcome == Decision.Outcome.APPROVED;
		ProposalStatus to = approved ? ProposalStatus.APPROVED : ProposalStatus.REJECTED;
		var now = clock.instant();
		int changed = proposals.decide(proposal.getId(), workspace.workspaceId(), ProposalStatus.PENDING, to, now);
		if (changed == 0) {
			ProposalStatus current = proposals.findByIdAndWorkspaceId(proposal.getId(), workspace.workspaceId())
					.map(Proposal::getStatus).orElse(null);
			throw new ApiException(HttpStatus.CONFLICT, "The proposal is " + current + ", only a pending one can be decided")
					.with("status", String.valueOf(current));
		}
		decisions.save(Decision.of(proposal.getId(), outcome, user.login(), now, comment));
		Map<String, Object> payload = new LinkedHashMap<>();
		payload.put("comment", comment);
		audit.record(new AuditEvent(workspace.workspaceId(),
				approved ? AuditEventType.DECISION_APPROVED : AuditEventType.DECISION_REJECTED, user.login(),
				proposal.getRunId(), proposal.getId(), proposal.getIssueNumber(), payload));
		if (approved) {
			events.publishEvent(new ProposalApproved(proposal.getId(), workspace.workspaceId()));
		}
	}
}
