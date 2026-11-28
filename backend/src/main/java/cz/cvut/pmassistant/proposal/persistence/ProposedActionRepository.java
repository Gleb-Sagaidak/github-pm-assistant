package cz.cvut.pmassistant.proposal.persistence;

import java.util.List;
import java.util.UUID;

import org.springframework.data.repository.Repository;

/**
 * Actions of proposals. They are reached through a proposal that was already opened within its workspace, so
 * there is no workspace in the lookups here.
 */
public interface ProposedActionRepository extends Repository<ProposedAction, UUID> {

	ProposedAction save(ProposedAction action);

	List<ProposedAction> findByProposalIdOrderBySeqAsc(UUID proposalId);
}
