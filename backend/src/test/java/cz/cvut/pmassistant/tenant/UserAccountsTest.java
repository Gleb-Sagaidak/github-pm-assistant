package cz.cvut.pmassistant.tenant;

import static org.assertj.core.api.Assertions.assertThat;

import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.data.jpa.test.autoconfigure.DataJpaTest;
import org.springframework.boot.jdbc.test.autoconfigure.AutoConfigureTestDatabase;
import org.springframework.context.annotation.Import;
import org.springframework.jdbc.core.JdbcTemplate;

import cz.cvut.pmassistant.agent.persistence.PostgresTestConfig;

import jakarta.persistence.EntityManager;

/** Signing in creates a user once and keeps them the same user when GitHub data changes. */
@DataJpaTest
@AutoConfigureTestDatabase(replace = AutoConfigureTestDatabase.Replace.NONE)
@Import({ PostgresTestConfig.class, UserAccounts.class })
class UserAccountsTest {

	@Autowired
	UserAccounts accounts;
	@Autowired
	JdbcTemplate jdbc;
	@Autowired
	EntityManager em;

	@Test
	void theFirstSignInCreatesTheUser() {
		CurrentUser user = accounts.signIn(5001, "ada", "Ada L.", "https://avatars/ada");
		em.flush();

		assertThat(user.githubUserId()).isEqualTo(5001);
		assertThat(user.login()).isEqualTo("ada");
		assertThat(jdbc.queryForObject("select count(*) from app_user", Integer.class)).isEqualTo(1);
		assertThat(jdbc.queryForObject("select name from app_user where id = ?", String.class, user.appUserId()))
				.isEqualTo("Ada L.");
	}

	@Test
	void aRenamedAccountIsTheSameUserWithTheNewLogin() {
		CurrentUser before = accounts.signIn(5001, "ada", "Ada L.", null);

		CurrentUser after = accounts.signIn(5001, "ada-lovelace", "Ada Lovelace", "https://avatars/new");
		em.flush();

		assertThat(after.appUserId()).isEqualTo(before.appUserId());
		assertThat(after.login()).isEqualTo("ada-lovelace");
		assertThat(jdbc.queryForObject("select count(*) from app_user", Integer.class)).isEqualTo(1);
		assertThat(jdbc.queryForObject("select avatar_url from app_user", String.class))
				.isEqualTo("https://avatars/new");
	}

	@Test
	void differentGitHubAccountsAreDifferentUsers() {
		CurrentUser ada = accounts.signIn(5001, "ada", null, null);
		CurrentUser bob = accounts.signIn(5002, "bob", null, null);

		assertThat(ada.appUserId()).isNotEqualTo(bob.appUserId());
	}
}
