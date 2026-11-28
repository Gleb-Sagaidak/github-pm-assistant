package cz.cvut.pmassistant.proposal;

import java.util.UUID;

/**
 * Published when a person has approved a proposal, inside the transaction that stores the decision. Whoever
 * listens for it after the commit may carry out the proposal; before the commit nothing may be written to GitHub.
 */
public record ProposalApproved(UUID proposalId, UUID workspaceId) {
}
