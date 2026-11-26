package cz.cvut.pmassistant.tenant.labels;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;

import java.time.Instant;
import java.util.List;
import java.util.Set;
import java.util.UUID;

import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.data.jpa.test.autoconfigure.DataJpaTest;
import org.springframework.boot.jdbc.test.autoconfigure.AutoConfigureTestDatabase;
import org.springframework.context.annotation.Import;
import org.springframework.http.HttpStatus;
import org.springframework.jdbc.core.JdbcTemplate;

import cz.cvut.pmassistant.agent.persistence.PostgresTestConfig;
import cz.cvut.pmassistant.api.ApiException;
import cz.cvut.pmassistant.audit.persistence.AuditEntry;
import cz.cvut.pmassistant.audit.persistence.AuditEntryRepository;
import cz.cvut.pmassistant.audit.persistence.JpaAuditLog;
import cz.cvut.pmassistant.github.model.Label;
import cz.cvut.pmassistant.github.model.RepoRef;
import cz.cvut.pmassistant.tenant.CurrentUser;
import cz.cvut.pmassistant.tenant.WorkspaceRef;
import cz.cvut.pmassistant.tenant.labels.RepositoryLabelService.LabelView;
import cz.cvut.pmassistant.tenant.labels.RepositoryLabelService.RepositoryLabels;
import cz.cvut.pmassistant.tenant.labels.RepositoryLabelService.RoleAssignment;
import cz.cvut.pmassistant.tenant.persistence.TenantFixtures;
import cz.cvut.pmassistant.tenant.persistence.WorkspaceRepo;
import cz.cvut.pmassistant.tenant.persistence.WorkspaceRepoRepository;

import jakarta.persistence.EntityManager;

/** Roles of labels: validated as a whole, defaults filled in, confirmed explicitly, and never across repositories. */
@DataJpaTest
@AutoConfigureTestDatabase(replace = AutoConfigureTestDatabase.Replace.NONE)
@Import({ PostgresTestConfig.class, RepositoryLabelService.class, JpaAuditLog.class })
class RepositoryLabelServiceTest {

	private static final Instant NOW = PostgresTestConfig.NOW;
	private static final CurrentUser ADA = new CurrentUser(UUID.randomUUID(), 5001, "ada");

	@Autowired
	RepositoryLabelService service;
	@Autowired
	WorkspaceRepoRepository repos;
	@Autowired
	RepositoryLabelRepository labels;
	@Autowired
	AuditEntryRepository audit;
	@Autowired
	EntityManager em;
	@Autowired
	JdbcTemplate jdbc;

	private final UUID workspaceId = UUID.randomUUID();
	private WorkspaceRef workspace;
	private WorkspaceRepo pm;
	private WorkspaceRepo docs;
	private RepositoryLabel bug;
	private RepositoryLabel high;
	private RepositoryLabel low;
	private RepositoryLabel backend;
	private RepositoryLabel foreign;

	@BeforeEach
	void twoRepositoriesWithLabels() {
		TenantFixtures.workspace(jdbc, workspaceId);
		workspace = new WorkspaceRef(workspaceId, 11, Set.of(), null);
		pm = repos.save(WorkspaceRepo.connect(workspaceId, new RepoRef(4242, "cvut-team", "pm"), NOW));
		docs = repos.save(WorkspaceRepo.connect(workspaceId, new RepoRef(4243, "cvut-team", "docs"), NOW));
		bug = label(pm, 1, "bug", "Something is broken");
		high = label(pm, 2, "priority: high", "Needs attention this sprint");
		low = label(pm, 3, "priority: low", null);
		backend = label(pm, 4, "area: backend", null);
		foreign = label(docs, 5, "type/docs", null);
		em.flush();
	}

	private RepositoryLabel label(WorkspaceRepo repo, long id, String name, String description) {
		return labels.save(RepositoryLabel.seen(repo.getId(), new Label(id, name, "ededed", description), NOW));
	}

	private static RoleAssignment role(RepositoryLabel label, LabelRole role, String definition, Integer rank) {
		return new RoleAssignment(label.getId(), role, definition, rank);
	}

	private static LabelView view(RepositoryLabels all, String name) {
		return all.labels().stream().filter(label -> label.name().equals(name)).findFirst().orElseThrow();
	}

	@Test
	void newLabelsAreListedWithoutARoleAndTheRepositoryIsNotConfirmed() {
		RepositoryLabels all = service.list(workspace, pm.getId());

		assertThat(all.repository()).isEqualTo("cvut-team/pm");
		assertThat(all.confirmed()).isFalse();
		assertThat(all.labels()).extracting(LabelView::name).containsExactly("area: backend", "bug", "priority: high",
				"priority: low");
		assertThat(all.labels()).allMatch(label -> label.role() == null);
	}

	@Test
	void rolesAreSetWithTheirDefinitionsTakenFromGitHubWhenNoneIsGiven() {
		RepositoryLabels result = service.assign(workspace, pm.getId(),
				List.of(role(bug, LabelRole.CATEGORY, null, null), role(high, LabelRole.PRIORITY, "  ", 1),
						role(low, LabelRole.PRIORITY, "Can wait", 2), role(backend, LabelRole.TOPIC, null, null)));

		LabelView bugView = view(result, "bug");
		assertThat(bugView.role()).isEqualTo(LabelRole.CATEGORY);
		assertThat(bugView.roleSource()).isEqualTo(RoleSource.USER);
		assertThat(bugView.definition()).isEqualTo("Something is broken");
		assertThat(view(result, "priority: high").definition()).isEqualTo("Needs attention this sprint");
		assertThat(view(result, "priority: high").priorityRank()).isEqualTo(1);
		assertThat(view(result, "priority: low").definition()).isEqualTo("Can wait");
		assertThat(view(result, "area: backend").role()).isEqualTo(LabelRole.TOPIC);
		assertThat(view(result, "area: backend").definition()).isNull();
	}

	@Test
	void aLabelOfAnotherRepositoryIsRefusedAndNothingChanges() {
		assertThatThrownBy(() -> service.assign(workspace, pm.getId(),
				List.of(role(bug, LabelRole.CATEGORY, null, null), role(foreign, LabelRole.CATEGORY, null, null))))
				.isInstanceOf(ApiException.class)
				.hasFieldOrPropertyWithValue("statusCode", HttpStatus.BAD_REQUEST).hasMessageContaining("does not belong");

		assertThat(bug.getRole()).as("all or nothing").isNull();
		assertThat(foreign.getRole()).isNull();
	}

	@Test
	void twoPrioritiesWithTheSameRankAreRefused() {
		assertThatThrownBy(() -> service.assign(workspace, pm.getId(),
				List.of(role(high, LabelRole.PRIORITY, null, 1), role(low, LabelRole.PRIORITY, null, 1))))
				.isInstanceOf(ApiException.class)
				.hasFieldOrPropertyWithValue("statusCode", HttpStatus.BAD_REQUEST).hasMessageContaining("rank 1");
	}

	@Test
	void aRankAlreadyUsedByAnExistingPriorityIsRefusedToo() {
		service.assign(workspace, pm.getId(), List.of(role(high, LabelRole.PRIORITY, null, 1)));

		assertThatThrownBy(() -> service.assign(workspace, pm.getId(), List.of(role(low, LabelRole.PRIORITY, null, 1))))
				.isInstanceOf(ApiException.class)
				.hasFieldOrPropertyWithValue("statusCode", HttpStatus.BAD_REQUEST).hasMessageContaining("rank 1");
		service.assign(workspace, pm.getId(), List.of(role(high, LabelRole.TOPIC, null, null),
				role(low, LabelRole.PRIORITY, null, 1)));
		assertThat(low.getPriorityRank()).as("a freed rank can be reused").isEqualTo(1);
	}

	@Test
	void ranksAreRequiredForPrioritiesAndForbiddenForOtherRoles() {
		assertThatThrownBy(() -> service.assign(workspace, pm.getId(), List.of(role(high, LabelRole.PRIORITY, null, null))))
				.isInstanceOf(ApiException.class)
				.hasFieldOrPropertyWithValue("statusCode", HttpStatus.BAD_REQUEST);
		assertThatThrownBy(() -> service.assign(workspace, pm.getId(), List.of(role(high, LabelRole.PRIORITY, null, 0))))
				.isInstanceOf(ApiException.class)
				.hasFieldOrPropertyWithValue("statusCode", HttpStatus.BAD_REQUEST);
		assertThatThrownBy(() -> service.assign(workspace, pm.getId(), List.of(role(bug, LabelRole.CATEGORY, null, 1))))
				.isInstanceOf(ApiException.class)
				.hasFieldOrPropertyWithValue("statusCode", HttpStatus.BAD_REQUEST);
	}

	@Test
	void aLabelGivenTwiceOrWithoutARoleOrRemovedFromGitHubIsRefused() {
		assertThatThrownBy(() -> service.assign(workspace, pm.getId(),
				List.of(role(bug, LabelRole.CATEGORY, null, null), role(bug, LabelRole.TOPIC, null, null))))
				.isInstanceOf(ApiException.class)
				.hasFieldOrPropertyWithValue("statusCode", HttpStatus.BAD_REQUEST).hasMessageContaining("twice");
		assertThatThrownBy(() -> service.assign(workspace, pm.getId(), List.of(role(bug, null, null, null))))
				.isInstanceOf(ApiException.class)
				.hasFieldOrPropertyWithValue("statusCode", HttpStatus.BAD_REQUEST).hasMessageContaining("no role");
		backend.markRemoved(NOW);
		assertThatThrownBy(() -> service.assign(workspace, pm.getId(), List.of(role(backend, LabelRole.TOPIC, null, null))))
				.isInstanceOf(ApiException.class)
				.hasFieldOrPropertyWithValue("statusCode", HttpStatus.BAD_REQUEST).hasMessageContaining("no longer exists");
	}

	@Test
	void confirmingStoresWhenAndWritesAnAuditEvent() {
		service.assign(workspace, pm.getId(), List.of(role(bug, LabelRole.CATEGORY, null, null),
				role(backend, LabelRole.TOPIC, null, null)));

		RepositoryLabels confirmed = service.confirm(workspace, pm.getId(), ADA);

		assertThat(confirmed.confirmed()).isTrue();
		assertThat(pm.getLabelsConfirmedAt()).isEqualTo(NOW);
		AuditEntry entry = audit.findByWorkspaceIdOrderByIdAsc(workspaceId).get(0);
		assertThat(entry.getType()).isEqualTo("LABELS_CONFIRMED");
		assertThat(entry.getActor()).isEqualTo("ada");
		assertThat(entry.getPayload()).containsEntry("repository", "cvut-team/pm");
		assertThat(entry.getPayload().get("labelsPerRole")).isEqualTo(java.util.Map.of("CATEGORY", 1, "TOPIC", 1));
	}

	@Test
	void changingRolesAfterTheConfirmationAsksForANewConfirmation() {
		service.confirm(workspace, pm.getId(), ADA);

		RepositoryLabels changed = service.assign(workspace, pm.getId(), List.of(role(bug, LabelRole.CATEGORY, null, null)));

		assertThat(changed.confirmed()).isFalse();
		assertThat(pm.getLabelsConfirmedAt()).isNull();
	}

	@Test
	void suggestedRolesAreStoredAsTheModelsAndTheConfirmationIsWithdrawn() {
		service.confirm(workspace, pm.getId(), ADA);

		RepositoryLabelService.Suggested stored = service.applySuggestions(workspace, pm.getId(), List.of(
				new RoleSuggestion("bug", LabelRole.CATEGORY, "Something does not work.", null),
				new RoleSuggestion("priority: high", LabelRole.PRIORITY, null, 1),
				new RoleSuggestion("priority: low", LabelRole.PRIORITY, " ", 2),
				new RoleSuggestion("area: backend", LabelRole.TOPIC, "Ignored for a topic.", null)));

		assertThat(stored.applied()).isEqualTo(4);
		assertThat(stored.skipped()).isZero();
		assertThat(stored.labels().confirmed()).isFalse();
		assertThat(pm.getLabelsConfirmedAt()).isNull();
		LabelView bugView = view(stored.labels(), "bug");
		assertThat(bugView.role()).isEqualTo(LabelRole.CATEGORY);
		assertThat(bugView.roleSource()).isEqualTo(RoleSource.LLM);
		assertThat(bugView.definition()).isEqualTo("Something does not work.");
		assertThat(view(stored.labels(), "priority: high").definition()).as("falls back to the description")
				.isEqualTo("Needs attention this sprint");
		assertThat(view(stored.labels(), "priority: low").priorityRank()).isEqualTo(2);
		assertThat(view(stored.labels(), "area: backend").definition()).isNull();
	}

	@Test
	void aRoleThatAPersonGaveIsNeverReplacedByASuggestion() {
		service.assign(workspace, pm.getId(), List.of(role(bug, LabelRole.CATEGORY, "Mine.", null)));
		backend.assign(LabelRole.TOPIC, RoleSource.DEV_SEED, null, null);

		RepositoryLabelService.Suggested stored = service.applySuggestions(workspace, pm.getId(), List.of(
				new RoleSuggestion("bug", LabelRole.IGNORE, null, null),
				new RoleSuggestion("area: backend", LabelRole.IGNORE, null, null),
				new RoleSuggestion("priority: high", LabelRole.PRIORITY, "Urgent.", 1)));

		assertThat(stored.applied()).isEqualTo(1);
		assertThat(stored.skipped()).isEqualTo(2);
		assertThat(bug.getRole()).isEqualTo(LabelRole.CATEGORY);
		assertThat(bug.getDefinition()).isEqualTo("Mine.");
		assertThat(backend.getRole()).isEqualTo(LabelRole.TOPIC);
	}

	@Test
	void aNewSuggestionReplacesAnEarlierSuggestionButNotARankOfAPerson() {
		service.applySuggestions(workspace, pm.getId(), List.of(
				new RoleSuggestion("priority: high", LabelRole.PRIORITY, "Urgent.", 1)));
		service.assign(workspace, pm.getId(), List.of(role(low, LabelRole.PRIORITY, "Can wait.", 2)));

		RepositoryLabelService.Suggested again = service.applySuggestions(workspace, pm.getId(), List.of(
				new RoleSuggestion("priority: high", LabelRole.PRIORITY, "Very urgent.", 2),
				new RoleSuggestion("bug", LabelRole.CATEGORY, "Broken.", null)));

		assertThat(again.applied()).isEqualTo(1);
		assertThat(again.skipped()).as("rank 2 is the person's").isEqualTo(1);
		assertThat(high.getDefinition()).as("the earlier suggestion stays").isEqualTo("Urgent.");
		assertThat(high.getPriorityRank()).isEqualTo(1);
		assertThat(bug.getRoleSource()).isEqualTo(RoleSource.LLM);
	}

	@Test
	void aSuggestionForALabelThatIsGoneOrUnknownOrWithoutARankIsSkipped() {
		backend.markRemoved(NOW);

		RepositoryLabelService.Suggested stored = service.applySuggestions(workspace, pm.getId(), List.of(
				new RoleSuggestion("area: backend", LabelRole.TOPIC, null, null),
				new RoleSuggestion("invented", LabelRole.TOPIC, null, null),
				new RoleSuggestion("priority: low", LabelRole.PRIORITY, "Can wait.", null),
				new RoleSuggestion("type/docs", LabelRole.CATEGORY, "Docs.", null)));

		assertThat(stored.applied()).isZero();
		assertThat(stored.skipped()).isEqualTo(4);
		assertThat(stored.labels().confirmed()).isFalse();
		assertThat(foreign.getRole()).as("a label of another repository").isNull();
	}

	@Test
	void suggestionsForARepositoryOfAnotherWorkspaceAreNotFound() {
		WorkspaceRef other = new WorkspaceRef(UUID.randomUUID(), 11, Set.of(), null);

		assertThatThrownBy(() -> service.applySuggestions(other, pm.getId(), List.of()))
				.isInstanceOf(ApiException.class)
				.hasFieldOrPropertyWithValue("statusCode", HttpStatus.NOT_FOUND);
	}

	@Test
	void aSnapshotIsRefusedUntilTheRolesAreConfirmed() {
		service.assign(workspace, pm.getId(), List.of(role(bug, LabelRole.CATEGORY, null, null)));

		assertThatThrownBy(() -> service.snapshot(workspace, pm.getId()))
				.isInstanceOf(ApiException.class)
				.hasFieldOrPropertyWithValue("statusCode", HttpStatus.CONFLICT).hasMessageContaining("cvut-team/pm");
	}

	@Test
	void aSnapshotHoldsOnlyLabelsAnAgentMayUseWithPrioritiesByRank() {
		RepositoryLabel wontfix = label(pm, 6, "wontfix", null);
		RepositoryLabel gone = label(pm, 7, "area: old", null);
		em.flush();
		service.assign(workspace, pm.getId(), List.of(role(bug, LabelRole.CATEGORY, null, null),
				role(low, LabelRole.PRIORITY, "Can wait", 2), role(high, LabelRole.PRIORITY, null, 1),
				role(backend, LabelRole.TOPIC, null, null), role(wontfix, LabelRole.IGNORE, null, null),
				role(gone, LabelRole.TOPIC, null, null)));
		gone.markRemoved(NOW);
		service.confirm(workspace, pm.getId(), ADA);

		LabelSnapshot snapshot = service.snapshot(workspace, pm.getId());

		assertThat(snapshot.categories()).extracting(LabelSnapshot.Entry::name).containsExactly("bug");
		assertThat(snapshot.priorities()).extracting(LabelSnapshot.Entry::name)
				.containsExactly("priority: high", "priority: low");
		assertThat(snapshot.priorities().get(0).definition()).isEqualTo("Needs attention this sprint");
		assertThat(snapshot.topics()).extracting(LabelSnapshot.Entry::name).containsExactly("area: backend");
		assertThat(snapshot.labels()).extracting(LabelSnapshot.Entry::name)
				.doesNotContain("wontfix", "area: old", "type/docs");
	}

	@Test
	void aLabelWithoutARoleIsNotInTheSnapshotAndNamesAreFoundIgnoringCase() {
		service.assign(workspace, pm.getId(), List.of(role(bug, LabelRole.CATEGORY, null, null)));
		service.confirm(workspace, pm.getId(), ADA);

		LabelSnapshot snapshot = service.snapshot(workspace, pm.getId());

		assertThat(snapshot.labels()).hasSize(1);
		assertThat(snapshot.find("BUG")).hasValueSatisfying(entry -> assertThat(entry.name()).isEqualTo("bug"));
		assertThat(snapshot.find("priority: high")).isEmpty();
	}

	@Test
	void aSnapshotOfARepositoryOfAnotherWorkspaceIsNotFound() {
		WorkspaceRef other = new WorkspaceRef(UUID.randomUUID(), 11, Set.of(), null);

		assertThatThrownBy(() -> service.snapshot(other, pm.getId())).isInstanceOf(ApiException.class)
				.hasFieldOrPropertyWithValue("statusCode", HttpStatus.NOT_FOUND);
	}

	@Test
	void aRepositoryOfAnotherWorkspaceIsNotFoundForListingAssigningAndConfirming() {
		WorkspaceRef other = new WorkspaceRef(UUID.randomUUID(), 11, Set.of(), null);

		assertThatThrownBy(() -> service.list(other, pm.getId())).isInstanceOf(ApiException.class)
				.hasFieldOrPropertyWithValue("statusCode", HttpStatus.NOT_FOUND);
		assertThatThrownBy(() -> service.assign(other, pm.getId(), List.of()))
				.isInstanceOf(ApiException.class)
				.hasFieldOrPropertyWithValue("statusCode", HttpStatus.NOT_FOUND);
		assertThatThrownBy(() -> service.confirm(other, pm.getId(), ADA)).isInstanceOf(ApiException.class)
				.hasFieldOrPropertyWithValue("statusCode", HttpStatus.NOT_FOUND);
		assertThat(audit.findByWorkspaceIdOrderByIdAsc(workspaceId)).isEmpty();
	}
}
