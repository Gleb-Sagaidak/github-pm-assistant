package cz.cvut.pmassistant.tenant.labels;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;
import static org.mockito.ArgumentMatchers.anyLong;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.never;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.when;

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
import org.springframework.test.context.bean.override.mockito.MockitoBean;

import cz.cvut.pmassistant.agent.persistence.PostgresTestConfig;
import cz.cvut.pmassistant.api.ApiException;
import cz.cvut.pmassistant.github.GitHubClients;
import cz.cvut.pmassistant.github.GitHubReader;
import cz.cvut.pmassistant.github.http.GitHubApiException;
import cz.cvut.pmassistant.github.model.Label;
import cz.cvut.pmassistant.github.model.RepoRef;
import cz.cvut.pmassistant.tenant.WorkspaceRef;
import cz.cvut.pmassistant.tenant.labels.LabelSyncService.SyncResult;
import cz.cvut.pmassistant.tenant.persistence.TenantFixtures;
import cz.cvut.pmassistant.tenant.persistence.WorkspaceRepo;
import cz.cvut.pmassistant.tenant.persistence.WorkspaceRepoRepository;

import jakarta.persistence.EntityManager;

/** Labels are matched to GitHub by their numeric id; each repository keeps its own set. */
@DataJpaTest
@AutoConfigureTestDatabase(replace = AutoConfigureTestDatabase.Replace.NONE)
@Import({ PostgresTestConfig.class, LabelSyncService.class })
class LabelSyncServiceTest {

	private static final Instant NOW = PostgresTestConfig.NOW;
	private static final long INSTALLATION = 11;
	private static final RepoRef PM = new RepoRef(4242, "cvut-team", "pm");
	private static final RepoRef DOCS = new RepoRef(4243, "cvut-team", "docs");

	@Autowired
	LabelSyncService sync;
	@Autowired
	WorkspaceRepoRepository repos;
	@Autowired
	RepositoryLabelRepository labels;
	@Autowired
	EntityManager em;
	@Autowired
	JdbcTemplate jdbc;
	@MockitoBean
	GitHubClients clients;

	private final GitHubReader reader = mock(GitHubReader.class);
	private final UUID workspaceId = UUID.randomUUID();
	private WorkspaceRepo pm;
	private WorkspaceRepo docs;

	@BeforeEach
	void aWorkspaceWithTwoRepositories() {
		TenantFixtures.workspace(jdbc, workspaceId);
		pm = repos.save(WorkspaceRepo.connect(workspaceId, PM, NOW));
		docs = repos.save(WorkspaceRepo.connect(workspaceId, DOCS, NOW));
		when(clients.readerFor(INSTALLATION)).thenReturn(reader);
	}

	private static Label label(long id, String name, String description) {
		return new Label(id, name, "d73a4a", description);
	}

	private List<RepositoryLabel> stored(WorkspaceRepo repo) {
		em.flush();
		em.clear();
		return labels.findByWorkspaceRepositoryId(repo.getId());
	}

	@Test
	void theLabelsOfARepositoryAreLoadedWithoutRoles() {
		when(reader.listLabels(PM)).thenReturn(List.of(label(1, "bug", "Something broken"), label(2, "area: backend", null),
				label(3, "priority: high", null)));

		SyncResult result = sync.sync(INSTALLATION, pm);

		assertThat(result).isEqualTo(new SyncResult(3, 0, 0));
		assertThat(stored(pm)).extracting(RepositoryLabel::getName).containsExactlyInAnyOrder("bug", "area: backend",
				"priority: high");
		assertThat(stored(pm)).allSatisfy(label -> {
			assertThat(label.getRole()).as("new labels have no role yet").isNull();
			assertThat(label.getRoleSource()).isNull();
			assertThat(label.isRemoved()).isFalse();
		});
		assertThat(jdbc.queryForObject("select labels_synced_at from workspace_repository where id = ?",
				java.sql.Timestamp.class, pm.getId())).isNotNull();
	}

	@Test
	void aRenamedLabelKeepsItsIdentityAndItsRole() {
		when(reader.listLabels(PM)).thenReturn(List.of(label(1, "bug", null)));
		sync.sync(INSTALLATION, pm);
		RepositoryLabel bug = stored(pm).get(0);
		bug.assign(LabelRole.CATEGORY, RoleSource.USER, "A defect", null);
		labels.save(bug);
		when(reader.listLabels(PM)).thenReturn(List.of(label(1, "type/bug", null)));

		SyncResult result = sync.sync(INSTALLATION, pm);

		assertThat(result).isEqualTo(new SyncResult(0, 1, 0));
		List<RepositoryLabel> after = stored(pm);
		assertThat(after).hasSize(1);
		assertThat(after.get(0).getName()).isEqualTo("type/bug");
		assertThat(after.get(0).getId()).isEqualTo(bug.getId());
		assertThat(after.get(0).getRole()).isEqualTo(LabelRole.CATEGORY);
	}

	@Test
	void aLabelThatVanishedIsMarkedRemovedAndComesBackWhenItReturns() {
		when(reader.listLabels(PM)).thenReturn(List.of(label(1, "bug", null), label(2, "wontfix", null)));
		sync.sync(INSTALLATION, pm);

		when(reader.listLabels(PM)).thenReturn(List.of(label(1, "bug", null)));
		assertThat(sync.sync(INSTALLATION, pm)).isEqualTo(new SyncResult(0, 0, 1));
		assertThat(stored(pm)).filteredOn(RepositoryLabel::isRemoved).extracting(RepositoryLabel::getName)
				.containsExactly("wontfix");

		when(reader.listLabels(PM)).thenReturn(List.of(label(1, "bug", null), label(2, "wontfix", null)));
		assertThat(sync.sync(INSTALLATION, pm)).isEqualTo(new SyncResult(0, 1, 0));
		assertThat(stored(pm)).noneMatch(RepositoryLabel::isRemoved);
	}

	@Test
	void synchronizingAgainChangesNothing() {
		when(reader.listLabels(PM)).thenReturn(List.of(label(1, "bug", null), label(2, "wontfix", null)));
		sync.sync(INSTALLATION, pm);

		assertThat(sync.sync(INSTALLATION, pm)).isEqualTo(new SyncResult(0, 0, 0));
		assertThat(stored(pm)).hasSize(2);
	}

	@Test
	void everyRepositoryKeepsItsOwnSetOfLabels() {
		when(reader.listLabels(PM)).thenReturn(List.of(label(1, "bug", null), label(2, "feature", null)));
		when(reader.listLabels(DOCS)).thenReturn(List.of(label(3, "type/docs", null), label(1, "bug", null)));

		sync.sync(INSTALLATION, pm);
		sync.sync(INSTALLATION, docs);

		assertThat(stored(pm)).extracting(RepositoryLabel::getName).containsExactlyInAnyOrder("bug", "feature");
		assertThat(stored(docs)).extracting(RepositoryLabel::getName).containsExactlyInAnyOrder("type/docs", "bug");
	}

	@Test
	void aRepositoryOfAnotherWorkspaceCannotBeSynchronized() {
		WorkspaceRef other = new WorkspaceRef(UUID.randomUUID(), INSTALLATION, Set.of(), null);

		assertThatThrownBy(() -> sync.syncRepository(other, pm.getId())).isInstanceOf(ApiException.class)
				.hasFieldOrPropertyWithValue("statusCode", HttpStatus.NOT_FOUND);

		verify(clients, never()).readerFor(anyLong());
	}

	@Test
	void aRepositoryOfTheWorkspaceIsSynchronizedThroughItsInstallation() {
		when(reader.listLabels(DOCS)).thenReturn(List.of(label(3, "type/docs", null)));
		WorkspaceRef workspace = new WorkspaceRef(workspaceId, INSTALLATION, Set.of(PM, DOCS), null);

		assertThat(sync.syncRepository(workspace, docs.getId())).isEqualTo(new SyncResult(1, 0, 0));
	}

	@Test
	void aGitHubFailureForOneRepositoryDoesNotStopTheOthers() {
		when(reader.listLabels(PM)).thenThrow(new GitHubApiException.Forbidden("no access", "GET",
				"/repos/cvut-team/pm/labels", "R1"));
		when(reader.listLabels(DOCS)).thenReturn(List.of(label(3, "type/docs", null)));

		sync.syncAll(INSTALLATION, workspaceId);

		assertThat(stored(pm)).isEmpty();
		assertThat(stored(docs)).extracting(RepositoryLabel::getName).containsExactly("type/docs");
		verify(reader).listLabels(PM);
	}
}
