package cz.cvut.pmassistant.proposal;

import java.time.Clock;
import java.time.Duration;
import java.time.Instant;
import java.util.ArrayList;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Locale;
import java.util.Map;
import java.util.UUID;
import java.util.concurrent.Executor;
import java.util.concurrent.RejectedExecutionException;

import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.beans.factory.annotation.Qualifier;
import org.springframework.boot.context.event.ApplicationReadyEvent;
import org.springframework.context.annotation.Lazy;
import org.springframework.context.event.EventListener;
import org.springframework.stereotype.Component;
import org.springframework.transaction.PlatformTransactionManager;
import org.springframework.transaction.TransactionDefinition;
import org.springframework.transaction.event.TransactionPhase;
import org.springframework.transaction.event.TransactionalEventListener;
import org.springframework.transaction.support.TransactionTemplate;

import cz.cvut.pmassistant.agent.triage.IssueSnapshot;
import cz.cvut.pmassistant.audit.AuditEvent;
import cz.cvut.pmassistant.audit.AuditEventType;
import cz.cvut.pmassistant.audit.AuditLog;
import cz.cvut.pmassistant.github.GitHubClients;
import cz.cvut.pmassistant.github.GitHubReader;
import cz.cvut.pmassistant.github.GitHubWriter;
import cz.cvut.pmassistant.github.http.GitHubApiException;
import cz.cvut.pmassistant.github.model.Label;
import cz.cvut.pmassistant.github.model.RepoRef;
import cz.cvut.pmassistant.proposal.persistence.ActionResult;
import cz.cvut.pmassistant.proposal.persistence.ActionResultRepository;
import cz.cvut.pmassistant.proposal.persistence.Proposal;
import cz.cvut.pmassistant.proposal.persistence.ProposalRepository;
import cz.cvut.pmassistant.proposal.persistence.ProposedAction;
import cz.cvut.pmassistant.proposal.persistence.ProposedActionRepository;
import cz.cvut.pmassistant.tenant.WorkspaceRef;

import tools.jackson.databind.json.JsonMapper;

/**
 * The one place that changes issues in GitHub (NFR1, NFR2). It acts only on a proposal that a person approved,
 * and only after the approval is committed: it listens for {@link ProposalApproved} after the commit and works on
 * a thread of its own. No other class may depend on {@link GitHubWriter}; an architecture test sees to that.
 * <p>
 * For an approved proposal it does this, writing every step to the audit log:
 * <ol>
 * <li>reads the issue and compares it with the snapshot the agent worked from. If the title, text, state,
 * labels or assignees are not the same, the proposal is stale: it ends as {@code FAILED} and not one request that
 * writes is sent;</li>
 * <li>carries out the actions in order. An action that is already true of the issue is skipped. A label that has
 * been deleted from the repository meanwhile fails the action, because GitHub would create it again;</li>
 * <li>stops at the first failure and takes back what was already done, newest first (a label added is removed, a
 * label removed is put back, an assignee added is unassigned), so that no half of a proposal is left on the issue
 * (NFR6). The proposal is {@code FAILED}.</li>
 * </ol>
 * GitHub has no transactions, so this is the best there is, and it can fail too: if taking an action back fails,
 * the proposal says that the issue needs a manual check. Also, a proposal still {@code APPROVED} when the application
 * starts was cut short by its stop: nobody knows what was applied, so it is failed with the same advice, not retried.
 * <p>
 * Every action leaves one {@link ActionResult}, unique per action, so executing a proposal twice cannot apply an
 * action twice. The status moves only out of {@code APPROVED}.
 */
@Component
public class ActionExecutor {

	private static final Logger log = LoggerFactory.getLogger(ActionExecutor.class);
	private static final JsonMapper JSON = JsonMapper.shared();
	private static final String ACTOR = "system";
	/** How old an approval must be at start-up to count as interrupted rather than just made. */
	private static final Duration INTERRUPTED_AFTER = Duration.ofMinutes(1);

	private final ProposalRepository proposals;
	private final ProposedActionRepository actions;
	private final ActionResultRepository results;
	private final AuditLog audit;
	private final GitHubClients clients;
	private final Executor worker;
	private final TransactionTemplate transaction;
	private final Clock clock;

	ActionExecutor(ProposalRepository proposals, ProposedActionRepository actions, ActionResultRepository results,
			AuditLog audit, @Lazy GitHubClients clients, @Qualifier("proposalExecutor") Executor worker,
			PlatformTransactionManager transactionManager, Clock clock) {
		this.proposals = proposals;
		this.actions = actions;
		this.results = results;
		this.audit = audit;
		this.clients = clients;
		this.worker = worker;
		// Each write is a transaction of its own. The listener below runs after the commit of the approval, where a
		// transaction that merely joined the old one would never be committed.
		this.transaction = new TransactionTemplate(transactionManager);
		this.transaction.setPropagationBehavior(TransactionDefinition.PROPAGATION_REQUIRES_NEW);
		this.clock = clock;
	}

	/** The approval is stored: hand the proposal to the worker. The request that approved it is long answered. */
	@TransactionalEventListener(phase = TransactionPhase.AFTER_COMMIT)
	void onApproved(ProposalApproved event) {
		try {
			worker.execute(() -> execute(event.workspace(), event.proposalId()));
		}
		catch (RejectedExecutionException e) {
			log.error("No worker for the proposal {}", event.proposalId(), e);
			finishFailed(event.workspace().workspaceId(), event.proposalId(), null,
					"No worker was free to carry the proposal out");
		}
	}

	/**
	 * Carries out an approved proposal. Does nothing if the proposal is not {@code APPROVED}. Never throws: a
	 * worker thread has nobody to tell, so a failure is logged and recorded on the proposal.
	 */
	public void execute(WorkspaceRef workspace, UUID proposalId) {
		try {
			carryOut(workspace, proposalId);
		}
		catch (RuntimeException e) {
			log.error("Carrying out the proposal {} failed unexpectedly", proposalId, e);
			try {
				finishFailed(workspace.workspaceId(), proposalId, null, "Unexpected error: " + e);
			}
			catch (RuntimeException again) {
				log.error("Could not record the failure of the proposal {}", proposalId, again);
			}
		}
	}

	/**
	 * At start-up, proposals still {@code APPROVED} are the ones whose execution the last stop cut short. They are
	 * not retried, because nobody knows which actions went through: they fail and say that the issue needs a manual
	 * check. A proposal approved in the last minute is left, in case an approval came in while the application was
	 * starting.
	 */
	@EventListener(ApplicationReadyEvent.class)
	void onReady() {
		try {
			failInterrupted(clock.instant().minus(INTERRUPTED_AFTER));
		}
		catch (RuntimeException e) {
			log.error("Could not look for proposals whose execution was interrupted", e);
		}
	}

	/** Fails the proposals approved before {@code approvedBefore} that are still {@code APPROVED}. */
	void failInterrupted(Instant approvedBefore) {
		for (Proposal proposal : proposals.findByStatusAndDecidedAtBefore(ProposalStatus.APPROVED, approvedBefore)) {
			log.warn("The execution of the proposal {} was interrupted", proposal.getId());
			Map<String, Object> payload = new LinkedHashMap<>();
			payload.put("reason", "The execution was interrupted when the application stopped");
			payload.put("manualCheck", true);
			finish(proposal, ProposalStatus.FAILED, AuditEventType.PROPOSAL_FAILED, payload);
		}
	}

	private void carryOut(WorkspaceRef workspace, UUID proposalId) {
		Proposal proposal = proposals.findByIdAndWorkspaceId(proposalId, workspace.workspaceId()).orElse(null);
		if (proposal == null || proposal.getStatus() != ProposalStatus.APPROVED) {
			log.warn("The proposal {} is not an approved one, nothing to carry out", proposalId);
			return;
		}
		RepoRef repo = workspace.repos().stream().filter(known -> known.githubRepoId() == proposal.getGithubRepoId())
				.findFirst().orElse(null);
		if (repo == null) {
			finishFailed(workspace.workspaceId(), proposalId, proposal, "The repository is no longer in the workspace");
			return;
		}
		List<ProposedAction> planned = actions.findByProposalIdOrderBySeqAsc(proposalId);

		GitHubReader reader = clients.readerFor(workspace.installationId());
		IssueSnapshot current;
		List<String> repositoryLabels = List.of();
		try {
			current = IssueSnapshot.from(reader.getIssue(repo, proposal.getIssueNumber()));
			if (planned.stream().anyMatch(action -> action.getType() == ActionType.ADD_LABEL)) {
				repositoryLabels = reader.listLabels(repo).stream().map(Label::name)
						.map(name -> name.toLowerCase(Locale.ROOT)).toList();
			}
		}
		catch (GitHubApiException e) {
			externalError(proposal, e);
			finishFailed(workspace.workspaceId(), proposalId, proposal, "GitHub could not be asked about the issue");
			return;
		}
		if (!current.hash().equals(proposal.getSnapshotHash())) {
			stale(proposal, JSON.treeToValue(proposal.getSnapshot(), IssueSnapshot.class).differences(current));
			return;
		}

		// Only now, with the issue known to be as the agent saw it, is the token that may write asked for.
		GitHubWriter writer = clients.writerFor(workspace.installationId());
		List<ProposedAction> applied = new ArrayList<>();
		for (ProposedAction action : planned) {
			Outcome outcome = apply(proposal, repo, writer, current, repositoryLabels, action);
			if (outcome == Outcome.APPLIED) {
				applied.add(action);
			}
			else if (outcome == Outcome.FAILED) {
				failAfterTakingBack(proposal, repo, reader, writer, action, applied);
				return;
			}
		}
		finish(proposal, ProposalStatus.APPLIED, AuditEventType.PROPOSAL_APPLIED, Map.of("actions", planned.size()));
	}

	private enum Outcome {
		APPLIED, SKIPPED, FAILED
	}

	private Outcome apply(Proposal proposal, RepoRef repo, GitHubWriter writer, IssueSnapshot current,
			List<String> repositoryLabels, ProposedAction action) {
		String value = action.getParams().get("value").asString();
		if (alreadyTrue(action.getType(), value, current)) {
			record(proposal, action, value, ActionResult.Status.SKIPPED, "The issue is already as the action wants it",
					null, AuditEventType.ACTION_SKIPPED);
			return Outcome.SKIPPED;
		}
		if (action.getType() == ActionType.ADD_LABEL && !repositoryLabels.contains(value.toLowerCase(Locale.ROOT))) {
			record(proposal, action, value, ActionResult.Status.FAILED, "The label no longer exists in the repository",
					null, AuditEventType.ACTION_FAILED);
			return Outcome.FAILED;
		}
		try {
			String requestId = write(writer, repo, proposal.getIssueNumber(), action.getType(), value);
			record(proposal, action, value, ActionResult.Status.APPLIED, null, requestId,
					AuditEventType.ACTION_APPLIED);
			return Outcome.APPLIED;
		}
		catch (GitHubApiException e) {
			record(proposal, action, value, ActionResult.Status.FAILED, e.getMessage(), e.requestId(),
					AuditEventType.ACTION_FAILED);
			externalError(proposal, e);
			return Outcome.FAILED;
		}
	}

	/** An action failed: takes back the ones done before it and ends the proposal, saying what became of them. */
	private void failAfterTakingBack(Proposal proposal, RepoRef repo, GitHubReader reader, GitHubWriter writer,
			ProposedAction failed, List<ProposedAction> applied) {
		List<Integer> notTakenBack = new ArrayList<>();
		for (ProposedAction action : applied.reversed()) {
			if (!takeBack(proposal, repo, reader, writer, action, failed.getSeq())) {
				notTakenBack.add(action.getSeq());
			}
		}
		Map<String, Object> payload = new LinkedHashMap<>();
		payload.put("reason", "Action " + failed.getSeq() + " failed");
		payload.put("takenBack", applied.stream().map(ProposedAction::getSeq).filter(seq -> !notTakenBack.contains(seq))
				.toList());
		payload.put("notTakenBack", notTakenBack);
		payload.put("manualCheck", !notTakenBack.isEmpty());
		finish(proposal, ProposalStatus.FAILED, AuditEventType.PROPOSAL_FAILED, payload);
	}

	/** @return whether the action was taken back; if not, the issue still carries its change */
	private boolean takeBack(Proposal proposal, RepoRef repo, GitHubReader reader, GitHubWriter writer,
			ProposedAction action, int failedSeq) {
		String value = action.getParams().get("value").asString();
		try {
			String requestId = switch (action.getType()) {
				case ADD_LABEL -> writer.removeLabel(repo, proposal.getIssueNumber(), value);
				case SET_ASSIGNEE -> writer.removeAssignees(repo, proposal.getIssueNumber(), List.of(value));
				case REMOVE_LABEL -> putBack(reader, writer, repo, proposal.getIssueNumber(), value);
			};
			Map<String, Object> payload = new LinkedHashMap<>();
			payload.put("seq", action.getSeq());
			payload.put("type", action.getType().name());
			payload.put("value", value);
			payload.put("githubRequestId", requestId);
			transaction.executeWithoutResult(tx -> {
				results.findByActionId(action.getId())
						.orElseThrow(() -> new IllegalStateException("No result for action " + action.getId()))
						.markReverted("Taken back because action " + failedSeq + " failed");
				audit.record(event(proposal, AuditEventType.ACTION_REVERTED, payload));
			});
			return true;
		}
		catch (GitHubApiException e) {
			externalError(proposal, e);
			return false;
		}
		catch (IllegalStateException e) {
			log.warn("Action {} of the proposal {} cannot be taken back: {}", action.getSeq(), proposal.getId(),
					e.getMessage());
			return false;
		}
	}

	/** A label that was removed goes back, unless it has been deleted from the repository: GitHub would create it. */
	private static String putBack(GitHubReader reader, GitHubWriter writer, RepoRef repo, int issue, String label) {
		boolean exists = reader.listLabels(repo).stream().anyMatch(known -> known.name().equalsIgnoreCase(label));
		if (!exists) {
			throw new IllegalStateException("The label '" + label + "' no longer exists, it cannot be put back");
		}
		return writer.addLabels(repo, issue, List.of(label));
	}

	private static boolean alreadyTrue(ActionType type, String value, IssueSnapshot current) {
		return switch (type) {
			case ADD_LABEL -> current.hasLabel(value);
			case REMOVE_LABEL -> !current.hasLabel(value);
			case SET_ASSIGNEE -> current.hasAssignee(value);
		};
	}

	private static String write(GitHubWriter writer, RepoRef repo, int issue, ActionType type, String value) {
		return switch (type) {
			case ADD_LABEL -> writer.addLabels(repo, issue, List.of(value));
			case REMOVE_LABEL -> writer.removeLabel(repo, issue, value);
			case SET_ASSIGNEE -> writer.addAssignees(repo, issue, List.of(value));
		};
	}

	/** The result of one action and its audit event, stored together. */
	private void record(Proposal proposal, ProposedAction action, String value, ActionResult.Status status,
			String detail, String requestId, AuditEventType type) {
		Map<String, Object> payload = new LinkedHashMap<>();
		payload.put("seq", action.getSeq());
		payload.put("type", action.getType().name());
		payload.put("value", value);
		payload.put("detail", detail);
		payload.put("githubRequestId", requestId);
		transaction.executeWithoutResult(tx -> {
			results.save(ActionResult.of(action.getId(), status, detail, requestId, clock.instant()));
			audit.record(event(proposal, type, payload));
		});
	}

	private void externalError(Proposal proposal, GitHubApiException e) {
		Map<String, Object> payload = new LinkedHashMap<>();
		payload.put("service", "github");
		payload.put("method", e.method());
		payload.put("path", e.path());
		payload.put("status", e.status());
		payload.put("githubRequestId", e.requestId());
		transaction.executeWithoutResult(tx -> audit.record(event(proposal, AuditEventType.EXTERNAL_API_ERROR, payload)));
	}

	private void stale(Proposal proposal, List<String> changed) {
		finish(proposal, ProposalStatus.FAILED, AuditEventType.PROPOSAL_STALE, Map.of("changed", changed));
	}

	/**
	 * Ends a proposal as failed with one event that says why. The proposal may not have been loaded yet (when the worker
	 * was missing or a bug got in the way); it is looked up then, and if it is gone there is nothing to end.
	 */
	private void finishFailed(UUID workspaceId, UUID proposalId, Proposal proposal, String reason) {
		Proposal known = proposal != null ? proposal : proposals.findByIdAndWorkspaceId(proposalId, workspaceId).orElse(null);
		if (known == null) {
			return;
		}
		finish(known, ProposalStatus.FAILED, AuditEventType.PROPOSAL_FAILED, Map.of("reason", reason));
	}

	/** The last step: the status moves out of {@code APPROVED}, together with the event that tells how it ended. */
	private void finish(Proposal proposal, ProposalStatus to, AuditEventType type, Map<String, Object> payload) {
		transaction.executeWithoutResult(tx -> {
			int changed = proposals.finish(proposal.getId(), proposal.getWorkspaceId(), ProposalStatus.APPROVED, to,
					to == ProposalStatus.APPLIED ? clock.instant() : null);
			if (changed == 0) {
				log.warn("The proposal {} was not approved any more when it ended as {}", proposal.getId(), to);
				return;
			}
			audit.record(event(proposal, type, payload));
		});
	}

	private static AuditEvent event(Proposal proposal, AuditEventType type, Map<String, Object> payload) {
		return new AuditEvent(proposal.getWorkspaceId(), type, ACTOR, proposal.getRunId(), proposal.getId(),
				proposal.getIssueNumber(), payload);
	}
}
