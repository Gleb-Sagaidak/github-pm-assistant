package cz.cvut.pmassistant.proposal.persistence;

import java.util.List;
import java.util.Optional;
import java.util.UUID;

import org.springframework.data.repository.Repository;

/** Results of actions, reached through a proposal that was already opened within its workspace. */
public interface ActionResultRepository extends Repository<ActionResult, UUID> {

	ActionResult save(ActionResult result);

	Optional<ActionResult> findByActionId(UUID actionId);

	List<ActionResult> findByActionIdIn(List<UUID> actionIds);
}
