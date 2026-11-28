package cz.cvut.pmassistant.proposal;

import java.time.Clock;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.Optional;
import java.util.UUID;

import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;

import cz.cvut.pmassistant.agent.triage.IssueSnapshot;
import cz.cvut.pmassistant.agent.triage.TriageAction;
import cz.cvut.pmassistant.agent.triage.TriageActionPlanner;
import cz.cvut.pmassistant.agent.triage.TriageResult;
import cz.cvut.pmassistant.audit.AuditEvent;
import cz.cvut.pmassistant.audit.AuditEventType;
import cz.cvut.pmassistant.audit.AuditLog;
import cz.cvut.pmassistant.proposal.persistence.Proposal;
import cz.cvut.pmassistant.proposal.persistence.ProposalRepository;
import cz.cvut.pmassistant.proposal.persistence.ProposedAction;
import cz.cvut.pmassistant.proposal.persistence.ProposedActionRepository;
import cz.cvut.pmassistant.tenant.labels.LabelSnapshot;

/**
 * Makes proposals out of finished runs. A proposal is what a person is asked to approve: nothing here, or
 * anywhere else before the approval, changes an issue in GitHub.
 */
@Service
public class ProposalService {

	private final ProposalRepository proposals;
	private final ProposedActionRepository actions;
	private final AuditLog audit;
	private final Clock clock;

	ProposalService(ProposalRepository proposals, ProposedActionRepository actions, AuditLog audit, Clock clock) {
		this.proposals = proposals;
		this.actions = actions;
		this.audit = audit;
		this.clock = clock;
	}

	/**
	 * Turns the answer of a completed triage run into a proposal. What the answer asks for is planned against the
	 * issue as it was when the run began; if that leaves nothing to change, there is no proposal and the audit log
	 * says so. The proposal and its audit event are stored together.
	 * <p>
	 * A run makes at most one proposal: asking again for the same run returns the one that exists.
	 *
	 * @param snapshot the issue as the run started, which the proposal is judged against later
	 * @return the new proposal's id, or empty if there was nothing to propose
	 */
	@Transactional
	public Optional<UUID> propose(UUID workspaceId, String agent, long githubRepoId, int issueNumber, UUID runId,
			IssueSnapshot snapshot, LabelSnapshot labels, TriageResult result) {
		Optional<Proposal> existing = proposals.findByRunIdAndWorkspaceId(runId, workspaceId);
		if (existing.isPresent()) {
			return Optional.of(existing.get().getId());
		}
		List<TriageAction> planned = TriageActionPlanner.plan(result, snapshot, labels);
		if (planned.isEmpty()) {
			audit.record(new AuditEvent(workspaceId, AuditEventType.NO_ACTIONS_NEEDED, agent, runId, null, issueNumber,
					null));
			return Optional.empty();
		}

		Proposal proposal = proposals
				.save(ProposalFactory.proposal(workspaceId, agent, githubRepoId, issueNumber, runId, snapshot, result,
						clock.instant()));
		List<ProposedAction> saved = ProposalFactory.actions(proposal.getId(), issueNumber, planned).stream()
				.map(actions::save).toList();
		audit.record(new AuditEvent(workspaceId, AuditEventType.PROPOSAL_CREATED, agent, runId, proposal.getId(),
				issueNumber, Map.of("actions", saved.stream().map(ProposalService::describe).toList())));
		return Optional.of(proposal.getId());
	}

	/** An action for the audit log: what it does and why. */
	private static Map<String, Object> describe(ProposedAction action) {
		Map<String, Object> description = new LinkedHashMap<>();
		description.put("seq", action.getSeq());
		description.put("type", action.getType().name());
		description.put("value", action.getParams().get("value").asString());
		description.put("justification", action.getJustification());
		return description;
	}
}
