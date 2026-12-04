package cz.cvut.pmassistant.suggestion;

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
import cz.cvut.pmassistant.suggestion.persistence.Suggestion;
import cz.cvut.pmassistant.suggestion.persistence.SuggestionRepository;
import cz.cvut.pmassistant.suggestion.persistence.SuggestedAction;
import cz.cvut.pmassistant.suggestion.persistence.SuggestedActionRepository;
import cz.cvut.pmassistant.tenant.labels.LabelSnapshot;

/**
 * Makes suggestions out of finished runs. A suggestion is what a person is asked to approve: nothing here, or
 * anywhere else before the approval, changes an issue in GitHub.
 */
@Service
public class SuggestionService {

	private final SuggestionRepository suggestions;
	private final SuggestedActionRepository actions;
	private final AuditLog audit;
	private final Clock clock;

	SuggestionService(SuggestionRepository suggestions, SuggestedActionRepository actions, AuditLog audit, Clock clock) {
		this.suggestions = suggestions;
		this.actions = actions;
		this.audit = audit;
		this.clock = clock;
	}

	/**
	 * Turns the answer of a completed triage run into a suggestion. What the answer asks for is planned against the
	 * issue as it was when the run began; if that leaves nothing to change, there is no suggestion and the audit log
	 * says so. The suggestion and its audit event are stored together.
	 * <p>
	 * A run makes at most one suggestion: asking again for the same run returns the one that exists.
	 *
	 * @param snapshot the issue as the run started, which the suggestion is judged against later
	 * @return the new suggestion's id, or empty if there was nothing to suggest
	 */
	@Transactional
	public Optional<UUID> suggest(UUID workspaceId, String agent, long githubRepoId, int issueNumber, UUID runId,
			IssueSnapshot snapshot, LabelSnapshot labels, TriageResult result) {
		Optional<Suggestion> existing = suggestions.findByRunIdAndWorkspaceId(runId, workspaceId);
		if (existing.isPresent()) {
			return Optional.of(existing.get().getId());
		}
		List<TriageAction> planned = TriageActionPlanner.plan(result, snapshot, labels);
		if (planned.isEmpty()) {
			audit.record(new AuditEvent(workspaceId, AuditEventType.NO_ACTIONS_NEEDED, agent, runId, null, issueNumber,
					null));
			return Optional.empty();
		}

		Suggestion suggestion = suggestions
				.save(SuggestionFactory.suggestion(workspaceId, agent, githubRepoId, issueNumber, runId, snapshot, result,
						clock.instant()));
		List<SuggestedAction> saved = SuggestionFactory.actions(suggestion.getId(), issueNumber, planned).stream()
				.map(actions::save).toList();
		audit.record(new AuditEvent(workspaceId, AuditEventType.SUGGESTION_CREATED, agent, runId, suggestion.getId(),
				issueNumber, Map.of("actions", saved.stream().map(SuggestionService::describe).toList())));
		return Optional.of(suggestion.getId());
	}

	/** An action for the audit log: what it does and why. */
	private static Map<String, Object> describe(SuggestedAction action) {
		Map<String, Object> description = new LinkedHashMap<>();
		description.put("seq", action.getSeq());
		description.put("type", action.getType().name());
		description.put("value", action.getParams().get("value").asString());
		description.put("justification", action.getJustification());
		return description;
	}
}
