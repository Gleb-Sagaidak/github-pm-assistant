package cz.cvut.pmassistant.tenant.labels;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.when;

import java.time.Instant;
import java.util.List;
import java.util.UUID;

import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.data.jpa.test.autoconfigure.DataJpaTest;
import org.springframework.boot.jdbc.test.autoconfigure.AutoConfigureTestDatabase;
import org.springframework.context.ApplicationEventPublisher;
import org.springframework.context.annotation.Import;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.test.context.bean.override.mockito.MockitoBean;
import org.springframework.transaction.PlatformTransactionManager;
import org.springframework.transaction.annotation.Propagation;
import org.springframework.transaction.annotation.Transactional;
import org.springframework.transaction.support.TransactionTemplate;

import cz.cvut.pmassistant.agent.persistence.PostgresTestConfig;
import cz.cvut.pmassistant.github.GitHubClients;
import cz.cvut.pmassistant.github.GitHubReader;
import cz.cvut.pmassistant.github.model.Label;
import cz.cvut.pmassistant.github.model.RepoRef;
import cz.cvut.pmassistant.tenant.WorkspaceCreated;
import cz.cvut.pmassistant.tenant.persistence.TenantFixtures;

/**
 * The labels of a new workspace are loaded when its creation is committed, and not when it is rolled back. The
 * test runs without a surrounding transaction so that commit and rollback really happen.
 */
@DataJpaTest
@AutoConfigureTestDatabase(replace = AutoConfigureTestDatabase.Replace.NONE)
@Import({ PostgresTestConfig.class, LabelSyncService.class })
@Transactional(propagation = Propagation.NOT_SUPPORTED)
class LabelSyncOnCreateTest {

	private static final long INSTALLATION = 11;
	private static final RepoRef PM = new RepoRef(4242, "cvut-team", "pm");

	@Autowired
	ApplicationEventPublisher events;
	@Autowired
	PlatformTransactionManager transactionManager;
	@Autowired
	JdbcTemplate jdbc;
	@MockitoBean
	GitHubClients clients;

	private final UUID workspaceId = UUID.randomUUID();

	@BeforeEach
	void aWorkspaceWithOneRepository() {
		TenantFixtures.workspace(jdbc, workspaceId);
		jdbc.update("""
				insert into workspace_repository (id, workspace_id, github_repo_id, owner, name, added_at)
				values (?, ?, 4242, 'cvut-team', 'pm', ?)""", UUID.randomUUID(), workspaceId,
				java.sql.Timestamp.from(Instant.now()));
		GitHubReader reader = mock(GitHubReader.class);
		when(reader.listLabels(PM)).thenReturn(List.of(new Label(1, "bug", "d73a4a", null)));
		when(clients.readerFor(INSTALLATION)).thenReturn(reader);
	}

	@AfterEach
	void clean() {
		TenantFixtures.clean(jdbc);
	}

	private int storedLabels() {
		return jdbc.queryForObject("select count(*) from repository_label", Integer.class);
	}

	@Test
	void theLabelsAreLoadedAfterTheCreationIsCommitted() {
		new TransactionTemplate(transactionManager).executeWithoutResult(status -> {
			events.publishEvent(new WorkspaceCreated(workspaceId, INSTALLATION, List.of(PM)));
			assertThat(storedLabels()).as("not before the commit").isZero();
		});

		assertThat(storedLabels()).isEqualTo(1);
	}

	@Test
	void nothingIsLoadedWhenTheCreationIsRolledBack() {
		assertThatThrownBy(() -> new TransactionTemplate(transactionManager).executeWithoutResult(status -> {
			events.publishEvent(new WorkspaceCreated(workspaceId, INSTALLATION, List.of(PM)));
			throw new IllegalStateException("creation failed");
		})).isInstanceOf(IllegalStateException.class);

		assertThat(storedLabels()).isZero();
	}
}
