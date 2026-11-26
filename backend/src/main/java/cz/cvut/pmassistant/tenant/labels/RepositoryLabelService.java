package cz.cvut.pmassistant.tenant.labels;

import java.time.Clock;
import java.time.Instant;
import java.util.Comparator;
import java.util.EnumMap;
import java.util.HashMap;
import java.util.HashSet;
import java.util.List;
import java.util.Locale;
import java.util.Map;
import java.util.Set;
import java.util.UUID;
import java.util.function.Function;
import java.util.stream.Collectors;

import org.springframework.http.HttpStatus;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;

import cz.cvut.pmassistant.api.ApiException;
import cz.cvut.pmassistant.audit.AuditEvent;
import cz.cvut.pmassistant.audit.AuditEventType;
import cz.cvut.pmassistant.audit.AuditLog;
import cz.cvut.pmassistant.tenant.CurrentUser;
import cz.cvut.pmassistant.tenant.WorkspaceRef;
import cz.cvut.pmassistant.tenant.persistence.WorkspaceRepo;
import cz.cvut.pmassistant.tenant.persistence.WorkspaceRepoRepository;

/**
 * The roles that the team lead gives to the labels of a repository, and their confirmation. Agents use only
 * labels with a role from a confirmed set, so every change of roles has to be confirmed again.
 */
@Service
public class RepositoryLabelService {

	/** One label as the screens show it. {@code removed}: GitHub no longer has it. */
	public record LabelView(UUID id, long githubLabelId, String name, String color, String description,
			LabelRole role, RoleSource roleSource, String definition, Integer priorityRank, boolean removed) {
	}

	/** The labels of one repository with the state of their confirmation. */
	public record RepositoryLabels(UUID repositoryId, String repository, boolean confirmed, Instant labelsSyncedAt,
			List<LabelView> labels) {
	}

	/**
	 * One role to set.
	 *
	 * @param labelId      our id of the label ({@link LabelView#id()})
	 * @param definition   what the label means; for categories and priorities it defaults to the description on GitHub
	 * @param priorityRank 1 is the most urgent; required for {@link LabelRole#PRIORITY} and not allowed otherwise
	 */
	public record RoleAssignment(UUID labelId, LabelRole role, String definition, Integer priorityRank) {
	}

	/**
	 * What came of storing suggested roles.
	 *
	 * @param applied how many labels got the role suggested for them
	 * @param skipped how many suggestions were not used (see {@link #applySuggestions})
	 */
	public record Suggested(RepositoryLabels labels, int applied, int skipped) {
	}

	private final WorkspaceRepoRepository repos;
	private final RepositoryLabelRepository labels;
	private final AuditLog audit;
	private final Clock clock;

	RepositoryLabelService(WorkspaceRepoRepository repos, RepositoryLabelRepository labels, AuditLog audit,
			Clock clock) {
		this.repos = repos;
		this.labels = labels;
		this.audit = audit;
		this.clock = clock;
	}

	/**
	 * @throws ApiException 404 if the repository is not connected to this workspace
	 */
	@Transactional(readOnly = true)
	public RepositoryLabels list(WorkspaceRef workspace, UUID repositoryId) {
		WorkspaceRepo repo = find(workspace, repositoryId);
		return view(repo, labels.findByWorkspaceRepositoryId(repo.getId()));
	}

	/**
	 * Sets the roles in the request and leaves the other labels as they are. It is all or nothing: if any entry is
	 * invalid, nothing is changed. A change withdraws the confirmation.
	 *
	 * @throws ApiException 404 if the repository is not connected to this workspace, 400 if an entry cannot be
	 *                      applied
	 */
	@Transactional
	public RepositoryLabels assign(WorkspaceRef workspace, UUID repositoryId, List<RoleAssignment> assignments) {
		WorkspaceRepo repo = find(workspace, repositoryId);
		List<RepositoryLabel> all = labels.findByWorkspaceRepositoryId(repo.getId());
		Map<UUID, RepositoryLabel> byId = all.stream()
				.collect(Collectors.toMap(RepositoryLabel::getId, Function.identity()));
		validate(assignments, byId, all);

		for (RoleAssignment assignment : assignments) {
			RepositoryLabel label = byId.get(assignment.labelId());
			label.assign(assignment.role(), RoleSource.USER, definitionOf(assignment, label),
					assignment.role() == LabelRole.PRIORITY ? assignment.priorityRank() : null);
			labels.save(label);
		}
		if (!assignments.isEmpty()) {
			repo.withdrawLabelConfirmation();
			repos.save(repo);
		}
		return view(repo, all);
	}

	/**
	 * Confirms the roles as they are now. Labels without a role are fine: agents treat them like ignored ones.
	 *
	 * @throws ApiException 404 if the repository is not connected to this workspace
	 */
	@Transactional
	public RepositoryLabels confirm(WorkspaceRef workspace, UUID repositoryId, CurrentUser user) {
		WorkspaceRepo repo = find(workspace, repositoryId);
		List<RepositoryLabel> all = labels.findByWorkspaceRepositoryId(repo.getId());
		repo.confirmLabels(clock.instant());
		repos.save(repo);

		Map<LabelRole, Integer> perRole = new EnumMap<>(LabelRole.class);
		all.stream().filter(label -> !label.isRemoved() && label.getRole() != null)
				.forEach(label -> perRole.merge(label.getRole(), 1, Integer::sum));
		Map<String, Object> payload = new HashMap<>();
		payload.put("repository", repo.toRepoRef().fullName());
		payload.put("githubRepoId", repo.getGithubRepoId());
		payload.put("labelsPerRole", perRole.entrySet().stream()
				.collect(Collectors.toMap(entry -> entry.getKey().name(), Map.Entry::getValue)));
		audit.record(AuditEvent.of(AuditEventType.LABELS_CONFIRMED, workspace.workspaceId(), user.login(), payload));
		return view(repo, all);
	}

	/**
	 * Stores the roles a model suggested. They are only suggestions: they are marked as the model's, a change
	 * withdraws the confirmation, and no agent relies on them until the team lead confirms.
	 * <p>
	 * A role that a person gave (or that was seeded for development) is never replaced. A suggestion is skipped
	 * too if its label has gone from GitHub, or if it asks for a priority rank that such a label already holds.
	 *
	 * @throws ApiException 404 if the repository is not connected to this workspace
	 */
	@Transactional
	public Suggested applySuggestions(WorkspaceRef workspace, UUID repositoryId, List<RoleSuggestion> suggestions) {
		WorkspaceRepo repo = find(workspace, repositoryId);
		List<RepositoryLabel> all = labels.findByWorkspaceRepositoryId(repo.getId());
		Map<String, RepositoryLabel> byName = new HashMap<>();
		all.stream().filter(label -> !label.isRemoved()).forEach(label -> byName.putIfAbsent(lower(label.getName()), label));
		Set<String> mentioned = new HashSet<>();
		suggestions.forEach(suggestion -> mentioned.add(lower(suggestion.name())));

		// The ranks that stay as they are: priorities of a person, and priorities the model does not mention now.
		Set<Integer> taken = new HashSet<>();
		for (RepositoryLabel label : all) {
			if (!label.isRemoved() && label.getRole() == LabelRole.PRIORITY
					&& (isPersonsRole(label) || !mentioned.contains(lower(label.getName())))) {
				taken.add(label.getPriorityRank());
			}
		}

		int applied = 0;
		int skipped = 0;
		for (RoleSuggestion suggestion : suggestions) {
			RepositoryLabel label = byName.get(lower(suggestion.name()));
			boolean usable = label != null && !isPersonsRole(label);
			if (usable && suggestion.role() == LabelRole.PRIORITY) {
				Integer rank = suggestion.priorityRank();
				usable = rank != null && rank > 0 && taken.add(rank);
			}
			if (!usable) {
				skipped++;
				continue;
			}
			boolean needsDefinition = suggestion.role() == LabelRole.CATEGORY || suggestion.role() == LabelRole.PRIORITY;
			String definition = !needsDefinition ? null
					: suggestion.definition() != null && !suggestion.definition().isBlank() ? suggestion.definition().strip()
							: label.getDescription();
			label.assign(suggestion.role(), RoleSource.LLM, definition,
					suggestion.role() == LabelRole.PRIORITY ? suggestion.priorityRank() : null);
			labels.save(label);
			applied++;
		}
		if (applied > 0) {
			repo.withdrawLabelConfirmation();
			repos.save(repo);
		}
		return new Suggested(view(repo, all), applied, skipped);
	}

	private static boolean isPersonsRole(RepositoryLabel label) {
		return label.getRoleSource() == RoleSource.USER || label.getRoleSource() == RoleSource.DEV_SEED;
	}

	private static String lower(String text) {
		return text.toLowerCase(Locale.ROOT);
	}

	/**
	 * The labels an agent run may use, as they are now. A repository whose roles are not confirmed gives nothing:
	 * agents never work on guessed roles.
	 *
	 * @throws ApiException 404 if the repository is not connected to this workspace, 409 if the team lead has not
	 *                      confirmed the roles
	 */
	@Transactional(readOnly = true)
	public LabelSnapshot snapshot(WorkspaceRef workspace, UUID repositoryId) {
		WorkspaceRepo repo = find(workspace, repositoryId);
		if (repo.getLabelsConfirmedAt() == null) {
			throw notConfirmed(repo.toRepoRef().fullName());
		}
		List<LabelSnapshot.Entry> entries = labels.findByWorkspaceRepositoryId(repo.getId()).stream()
				.filter(label -> !label.isRemoved() && label.getRole() != null && label.getRole() != LabelRole.IGNORE)
				.map(label -> new LabelSnapshot.Entry(label.getName(), label.getDescription(), label.getRole(),
						label.getDefinition() != null ? label.getDefinition() : label.getDescription(),
						label.getRole() == LabelRole.PRIORITY ? label.getPriorityRank() : null))
				.toList();
		return new LabelSnapshot(entries);
	}

	private static void validate(List<RoleAssignment> assignments, Map<UUID, RepositoryLabel> byId,
			List<RepositoryLabel> all) {
		Set<UUID> seen = new HashSet<>();
		Map<UUID, Integer> ranks = new HashMap<>();
		for (RepositoryLabel label : all) {
			if (label.getRole() == LabelRole.PRIORITY && !label.isRemoved()) {
				ranks.put(label.getId(), label.getPriorityRank());
			}
		}
		for (RoleAssignment assignment : assignments) {
			RepositoryLabel label = byId.get(assignment.labelId());
			if (label == null) {
				throw invalid("Label " + assignment.labelId() + " does not belong to this repository");
			}
			if (!seen.add(assignment.labelId())) {
				throw invalid("Label " + label.getName() + " is given twice");
			}
			if (label.isRemoved()) {
				throw invalid("Label " + label.getName() + " no longer exists on GitHub");
			}
			if (assignment.role() == null) {
				throw invalid("Label " + label.getName() + " has no role");
			}
			if (assignment.role() == LabelRole.PRIORITY) {
				if (assignment.priorityRank() == null || assignment.priorityRank() <= 0) {
					throw invalid("Priority label " + label.getName() + " needs a rank of 1 or more");
				}
				ranks.put(label.getId(), assignment.priorityRank());
			}
			else {
				if (assignment.priorityRank() != null) {
					throw invalid("Only a priority label has a rank: " + label.getName());
				}
				ranks.remove(label.getId());
			}
		}
		Set<Integer> used = new HashSet<>();
		for (Integer rank : ranks.values()) {
			if (!used.add(rank)) {
				throw invalid("Priority rank " + rank + " is used by more than one label");
			}
		}
	}

	/** Roles the team lead sent that cannot be applied; nothing was changed. */
	private static ApiException invalid(String detail) {
		return new ApiException(HttpStatus.BAD_REQUEST, detail);
	}

	/** No agent may work on a repository whose label roles the team lead has not confirmed. */
	public static ApiException notConfirmed(String repository) {
		return new ApiException(HttpStatus.CONFLICT,
				"The label roles of " + repository + " are not confirmed yet: confirm them first");
	}

	private static String definitionOf(RoleAssignment assignment, RepositoryLabel label) {
		if (assignment.definition() != null && !assignment.definition().isBlank()) {
			return assignment.definition().strip();
		}
		boolean needsDefinition = assignment.role() == LabelRole.CATEGORY || assignment.role() == LabelRole.PRIORITY;
		return needsDefinition ? label.getDescription() : null;
	}

	private WorkspaceRepo find(WorkspaceRef workspace, UUID repositoryId) {
		return repos.getInWorkspace(repositoryId, workspace.workspaceId());
	}

	private static RepositoryLabels view(WorkspaceRepo repo, List<RepositoryLabel> all) {
		List<LabelView> views = all.stream()
				.sorted(Comparator.comparing(RepositoryLabel::isRemoved)
						.thenComparing(label -> label.getName().toLowerCase()))
				.map(label -> new LabelView(label.getId(), label.getGithubLabelId(), label.getName(),
						label.getColor(), label.getDescription(), label.getRole(), label.getRoleSource(),
						label.getDefinition(), label.getPriorityRank(), label.isRemoved()))
				.toList();
		return new RepositoryLabels(repo.getId(), repo.toRepoRef().fullName(), repo.getLabelsConfirmedAt() != null,
				repo.getLabelsSyncedAt(), views);
	}
}
