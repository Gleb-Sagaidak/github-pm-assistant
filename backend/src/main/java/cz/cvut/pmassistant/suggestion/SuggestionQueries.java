package cz.cvut.pmassistant.suggestion;

import java.time.Instant;
import java.util.List;
import java.util.Map;
import java.util.UUID;
import java.util.function.Function;
import java.util.stream.Collectors;

import org.springframework.context.annotation.Lazy;
import org.springframework.data.domain.PageRequest;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;

import cz.cvut.pmassistant.agent.triage.IssueSnapshot;
import cz.cvut.pmassistant.api.ApiException;
import cz.cvut.pmassistant.github.GitHubClients;
import cz.cvut.pmassistant.github.http.GitHubApiException;
import cz.cvut.pmassistant.github.model.RepoRef;
import cz.cvut.pmassistant.suggestion.persistence.ActionResult;
import cz.cvut.pmassistant.suggestion.persistence.ActionResultRepository;
import cz.cvut.pmassistant.suggestion.persistence.Decision;
import cz.cvut.pmassistant.suggestion.persistence.DecisionRepository;
import cz.cvut.pmassistant.suggestion.persistence.Suggestion;
import cz.cvut.pmassistant.suggestion.persistence.SuggestionRepository;
import cz.cvut.pmassistant.suggestion.persistence.SuggestedAction;
import cz.cvut.pmassistant.suggestion.persistence.SuggestedActionRepository;
import cz.cvut.pmassistant.tenant.WorkspaceRef;

import tools.jackson.databind.JsonNode;

/** Reading suggestions back. A suggestion is found only through the workspace it belongs to. */
@Service
public class SuggestionQueries {

	/** How many suggestions a page holds. */
	public static final int PAGE_SIZE = 20;

	/** What an action does, in short: its type and the label or login it is about. */
	public record ActionBrief(String type, String value) {
	}

	/**
	 * A suggestion in a list; the title is that of the issue when the agent looked at it.
	 *
	 * @param actions what it would change, in the order of application
	 */
	public record Summary(UUID id, String status, long repoId, int issueNumber, String title, String agent,
			Instant createdAt, Instant decidedAt, List<ActionBrief> actions) {
	}

	/** A page of suggestions, newest first; {@code hasMore} tells whether a next page exists. */
	public record Page(int page, boolean hasMore, List<Summary> suggestions) {
	}

	/** What happened to an action when the suggestion was executed. */
	public record ResultView(String status, String detail, String githubRequestId, Instant executedAt) {
	}

	/** One action, with its result once the suggestion has been executed (null before). */
	public record ActionView(UUID id, int seq, String type, JsonNode params, String justification, ResultView result) {
	}

	public record DecisionView(String outcome, String decidedBy, Instant decidedAt, String comment) {
	}

	/**
	 * The issue as it is on GitHub now.
	 *
	 * @param changedSince true if it differs from what the agent saw: the suggestion would be refused as stale
	 */
	public record CurrentIssue(IssueSnapshot issue, boolean changedSince) {
	}

	/**
	 * A suggestion with everything a person needs to decide on it.
	 *
	 * @param runId        the run that made it; its steps are shown by the runs API
	 * @param snapshot     the issue as the agent saw it
	 * @param justification the whole answer of the agent, with the reasons
	 * @param decision     null until somebody has decided
	 * @param currentIssue null if GitHub could not be asked or the repository is no longer in the workspace
	 */
	public record Detail(UUID id, String status, long repoId, int issueNumber, UUID runId, String agent,
			Instant createdAt, Instant decidedAt, Instant appliedAt, JsonNode snapshot, JsonNode justification,
			List<ActionView> actions, DecisionView decision, CurrentIssue currentIssue) {
	}

	private final SuggestionRepository suggestions;
	private final SuggestedActionRepository actions;
	private final DecisionRepository decisions;
	private final ActionResultRepository results;
	private final GitHubClients clients;

	SuggestionQueries(SuggestionRepository suggestions, SuggestedActionRepository actions, DecisionRepository decisions,
			ActionResultRepository results, @Lazy GitHubClients clients) {
		this.suggestions = suggestions;
		this.actions = actions;
		this.decisions = decisions;
		this.results = results;
		this.clients = clients;
	}

	/**
	 * @param status only suggestions in this status, or null for all
	 * @param page   counting from zero
	 */
	@Transactional(readOnly = true)
	public Page list(WorkspaceRef workspace, SuggestionStatus status, int page) {
		int number = Math.max(page, 0);
		List<Suggestion> found = find(workspace, status, number);
		// A full page may be the last one: look at the next to know.
		boolean hasMore = found.size() == PAGE_SIZE && !find(workspace, status, number + 1).isEmpty();
		Map<UUID, List<ActionBrief>> briefs = actions
				.findBySuggestionIdInOrderBySeqAsc(found.stream().map(Suggestion::getId).toList()).stream()
				.collect(Collectors.groupingBy(SuggestedAction::getSuggestionId,
						Collectors.mapping(SuggestionQueries::brief, Collectors.toList())));
		return new Page(number, hasMore,
				found.stream().map(suggestion -> summary(suggestion, briefs.getOrDefault(suggestion.getId(), List.of()))).toList());
	}

	private static ActionBrief brief(SuggestedAction action) {
		JsonNode value = action.getParams().get("value");
		return new ActionBrief(action.getType().name(), value == null ? null : value.asString());
	}

	private List<Suggestion> find(WorkspaceRef workspace, SuggestionStatus status, int page) {
		PageRequest request = PageRequest.of(page, PAGE_SIZE);
		return status == null ? suggestions.findByWorkspaceIdOrderByCreatedAtDesc(workspace.workspaceId(), request)
				: suggestions.findByWorkspaceIdAndStatusOrderByCreatedAtDesc(workspace.workspaceId(), status, request);
	}

	/**
	 * @throws ApiException 404 if there is no such suggestion in this workspace; one of another workspace looks the same
	 */
	@Transactional(readOnly = true)
	public Detail get(WorkspaceRef workspace, UUID id) {
		Suggestion suggestion = suggestions.findByIdAndWorkspaceId(id, workspace.workspaceId())
				.orElseThrow(() -> ApiException.notFound("Suggestion " + id + " not found in this workspace"));
		List<SuggestedAction> planned = actions.findBySuggestionIdOrderBySeqAsc(id);
		Map<UUID, ActionResult> done = results.findByActionIdIn(planned.stream().map(SuggestedAction::getId).toList())
				.stream().collect(Collectors.toMap(ActionResult::getActionId, Function.identity()));
		List<ActionView> views = planned.stream()
				.map(action -> new ActionView(action.getId(), action.getSeq(), action.getType().name(),
						action.getParams(), action.getJustification(), result(done.get(action.getId()))))
				.toList();
		DecisionView decision = decisions.findBySuggestionId(id).map(SuggestionQueries::decision).orElse(null);
		return new Detail(suggestion.getId(), suggestion.getStatus().name(), suggestion.getGithubRepoId(),
				suggestion.getIssueNumber(), suggestion.getRunId(), suggestion.getAgent(), suggestion.getCreatedAt(),
				suggestion.getDecidedAt(), suggestion.getAppliedAt(), suggestion.getSnapshot(), suggestion.getJustification(),
				views, decision, currentIssue(workspace, suggestion));
	}

	/** The issue as it is now, read when the suggestion is opened; GitHub being out of reach is not an error here. */
	private CurrentIssue currentIssue(WorkspaceRef workspace, Suggestion suggestion) {
		RepoRef repo = workspace.repos().stream().filter(known -> known.githubRepoId() == suggestion.getGithubRepoId())
				.findFirst().orElse(null);
		if (repo == null) {
			return null;
		}
		try {
			IssueSnapshot now = IssueSnapshot.from(
					clients.readerFor(workspace.installationId()).getIssue(repo, suggestion.getIssueNumber()));
			return new CurrentIssue(now, !now.hash().equals(suggestion.getSnapshotHash()));
		}
		catch (GitHubApiException e) {
			return null;
		}
	}

	private static Summary summary(Suggestion suggestion, List<ActionBrief> actions) {
		JsonNode title = suggestion.getSnapshot().get("title");
		return new Summary(suggestion.getId(), suggestion.getStatus().name(), suggestion.getGithubRepoId(),
				suggestion.getIssueNumber(), title == null ? null : title.asString(), suggestion.getAgent(),
				suggestion.getCreatedAt(), suggestion.getDecidedAt(), actions);
	}

	private static ResultView result(ActionResult result) {
		return result == null ? null : new ResultView(result.getStatus().name(), result.getDetail(),
				result.getGithubRequestId(), result.getExecutedAt());
	}

	private static DecisionView decision(Decision decision) {
		return new DecisionView(decision.getOutcome().name(), decision.getDecidedBy(), decision.getDecidedAt(),
				decision.getComment());
	}
}
