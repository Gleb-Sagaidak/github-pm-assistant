package cz.cvut.pmassistant.tenant;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;

import java.time.Instant;
import java.util.List;
import java.util.Map;

import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.data.jpa.test.autoconfigure.DataJpaTest;
import org.springframework.boot.jdbc.test.autoconfigure.AutoConfigureTestDatabase;
import org.springframework.context.annotation.Import;
import org.springframework.http.HttpStatus;
import org.springframework.jdbc.core.JdbcTemplate;

import cz.cvut.pmassistant.agent.persistence.PostgresTestConfig;
import cz.cvut.pmassistant.api.ApiException;
import cz.cvut.pmassistant.github.model.Installation;
import cz.cvut.pmassistant.tenant.persistence.GitHubInstallation;

import jakarta.persistence.EntityManager;

/** An installation is stored only if GitHub itself lists it for the user; later sightings refresh it. */
@DataJpaTest
@AutoConfigureTestDatabase(replace = AutoConfigureTestDatabase.Replace.NONE)
@Import({ PostgresTestConfig.class, InstallationService.class })
class InstallationServiceTest {

	private static final Instant NOW = PostgresTestConfig.NOW;

	@Autowired
	InstallationService service;
	@Autowired
	EntityManager em;
	@Autowired
	JdbcTemplate jdbc;

	private static Installation installation(long id, String login, Instant suspendedAt) {
		return new Installation(id, new Installation.Account(77, login, "Organization"), "selected", Map.of(),
				suspendedAt, NOW, NOW);
	}

	private int stored() {
		em.flush();
		return jdbc.queryForObject("select count(*) from github_installation", Integer.class);
	}

	@Test
	void anInstallationTheUserCanSeeIsStored() {
		GitHubInstallation saved = service.acceptFromSetup(11,
				List.of(installation(10, "other", null), installation(11, "cvut-team", null)));

		assertThat(saved.getGithubInstallationId()).isEqualTo(11);
		assertThat(saved.getAccountLogin()).isEqualTo("cvut-team");
		assertThat(stored()).isEqualTo(1);
	}

	@Test
	void anIdThatTheUserCannotSeeIsRefusedAndNothingIsStored() {
		assertThatThrownBy(() -> service.acceptFromSetup(99, List.of(installation(11, "cvut-team", null))))
				.isInstanceOf(ApiException.class)
				.hasFieldOrPropertyWithValue("statusCode", HttpStatus.FORBIDDEN);
		assertThatThrownBy(() -> service.acceptFromSetup(11, List.of()))
				.isInstanceOf(ApiException.class)
				.hasFieldOrPropertyWithValue("statusCode", HttpStatus.FORBIDDEN);

		assertThat(stored()).isZero();
	}

	@Test
	void seeingTheSameInstallationAgainRefreshesItInsteadOfAddingOne() {
		service.acceptFromSetup(11, List.of(installation(11, "cvut-team", null)));

		GitHubInstallation again = service.acceptFromSetup(11,
				List.of(installation(11, "cvut-team-renamed", NOW)));

		assertThat(again.getAccountLogin()).isEqualTo("cvut-team-renamed");
		assertThat(again.isUsable()).as("suspended on GitHub").isFalse();
		assertThat(stored()).isEqualTo(1);
	}

	@Test
	void anUninstalledInstallationIsMarkedAndComesBackWhenInstalledAgain() {
		service.acceptFromSetup(11, List.of(installation(11, "cvut-team", null)));

		service.markRemoved(11);
		em.flush();
		assertThat(jdbc.queryForObject("select removed_at is not null from github_installation", Boolean.class))
				.isTrue();

		GitHubInstallation back = service.acceptFromSetup(11, List.of(installation(11, "cvut-team", null)));
		assertThat(back.isUsable()).isTrue();
	}

	@Test
	void markingAnUnknownInstallationDoesNothing() {
		service.markRemoved(404);

		assertThat(stored()).isZero();
	}
}
