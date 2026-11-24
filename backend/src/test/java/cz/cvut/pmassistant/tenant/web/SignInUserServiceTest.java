package cz.cvut.pmassistant.tenant.web;

import static org.assertj.core.api.Assertions.assertThat;

import java.util.List;
import java.util.Map;
import java.util.UUID;

import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.data.jpa.test.autoconfigure.DataJpaTest;
import org.springframework.boot.jdbc.test.autoconfigure.AutoConfigureTestDatabase;
import org.springframework.context.annotation.Import;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.security.oauth2.client.authentication.OAuth2AuthenticationToken;
import org.springframework.security.oauth2.core.user.DefaultOAuth2User;
import org.springframework.security.oauth2.core.user.OAuth2User;

import cz.cvut.pmassistant.agent.persistence.PostgresTestConfig;
import cz.cvut.pmassistant.tenant.CurrentUser;
import cz.cvut.pmassistant.tenant.UserAccounts;

import jakarta.persistence.EntityManager;

/** The sign-in hook stores the user and puts our id on the principal; {@link CurrentUser} reads it back. */
@DataJpaTest
@AutoConfigureTestDatabase(replace = AutoConfigureTestDatabase.Replace.NONE)
@Import({ PostgresTestConfig.class, UserAccounts.class })
class SignInUserServiceTest {

	@Autowired
	UserAccounts accounts;
	@Autowired
	JdbcTemplate jdbc;
	@Autowired
	EntityManager em;

	/** What GitHub's {@code GET /user} returns, reduced to what we read. */
	private static OAuth2User githubProfile(int id, String login) {
		Map<String, Object> attributes = Map.of("id", id, "login", login, "name", "Ada L.",
				"avatar_url", "https://avatars/" + login);
		return new DefaultOAuth2User(List.of(), attributes, "id");
	}

	@Test
	void signingInStoresTheUserAndTheCurrentUserIsReadFromThePrincipal() {
		SignInUserService service = new SignInUserService(request -> githubProfile(5001, "ada"), accounts);

		OAuth2User principal = service.loadUser(null);
		em.flush();

		UUID stored = jdbc.queryForObject("select id from app_user where github_user_id = 5001", UUID.class);
		OAuth2AuthenticationToken authentication = new OAuth2AuthenticationToken(principal, List.of(), "github");
		assertThat(CurrentUser.from(authentication)).isEqualTo(new CurrentUser(stored, 5001, "ada"));
		assertThat(principal.getName()).as("still named by the GitHub id").isEqualTo("5001");
	}

	@Test
	void theSameAccountSigningInTwiceIsOneUser() {
		SignInUserService first = new SignInUserService(request -> githubProfile(5001, "ada"), accounts);
		SignInUserService renamed = new SignInUserService(request -> githubProfile(5001, "ada-lovelace"), accounts);

		first.loadUser(null);
		OAuth2User principal = renamed.loadUser(null);
		em.flush();

		assertThat(jdbc.queryForObject("select count(*) from app_user", Integer.class)).isEqualTo(1);
		assertThat(principal.<String>getAttribute("login")).isEqualTo("ada-lovelace");
	}
}
