package cz.cvut.pmassistant.tenant;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;

import cz.cvut.pmassistant.api.ApiException;
import java.time.Clock;
import java.time.Duration;
import java.time.Instant;
import java.time.ZoneOffset;
import java.util.List;
import java.util.Map;

import org.junit.jupiter.api.Test;
import org.springframework.http.HttpStatus;
import org.springframework.security.authentication.TestingAuthenticationToken;
import org.springframework.security.core.Authentication;
import org.springframework.security.oauth2.client.InMemoryOAuth2AuthorizedClientService;
import org.springframework.security.oauth2.client.OAuth2AuthorizedClient;
import org.springframework.security.oauth2.client.OAuth2AuthorizedClientService;
import org.springframework.security.oauth2.client.authentication.OAuth2AuthenticationToken;
import org.springframework.security.oauth2.client.registration.ClientRegistration;
import org.springframework.security.oauth2.client.registration.InMemoryClientRegistrationRepository;
import org.springframework.security.oauth2.core.AuthorizationGrantType;
import org.springframework.security.oauth2.core.OAuth2AccessToken;
import org.springframework.security.oauth2.core.user.DefaultOAuth2User;

/** The user's token is read from the session's store at call time, and a missing or expired one is an error. */
class UserGitHubAccessTest {

	private static final Instant NOW = Instant.parse("2026-11-24T10:00:00Z");
	private static final Clock CLOCK = Clock.fixed(NOW, ZoneOffset.UTC);

	private final ClientRegistration registration = ClientRegistration.withRegistrationId("github")
			.clientId("client").authorizationGrantType(AuthorizationGrantType.AUTHORIZATION_CODE)
			.redirectUri("{baseUrl}/login/oauth2/code/github")
			.authorizationUri("https://github.com/login/oauth/authorize")
			.tokenUri("https://github.com/login/oauth/access_token").build();
	private final OAuth2AuthorizedClientService store = new InMemoryOAuth2AuthorizedClientService(
			new InMemoryClientRegistrationRepository(registration));
	private final UserGitHubAccess access = new UserGitHubAccess(store, null, CLOCK);

	private OAuth2AuthenticationToken signedIn() {
		DefaultOAuth2User principal = new DefaultOAuth2User(List.of(), Map.of("id", 5001), "id");
		return new OAuth2AuthenticationToken(principal, List.of(), "github");
	}

	private void store(Authentication authentication, Instant expiresAt) {
		OAuth2AccessToken token = new OAuth2AccessToken(OAuth2AccessToken.TokenType.BEARER, "ghu_secret",
				NOW.minus(Duration.ofHours(1)), expiresAt);
		store.saveAuthorizedClient(new OAuth2AuthorizedClient(registration, authentication.getName(), token),
				authentication);
	}

	@Test
	void theTokenOfTheSessionIsReturned() {
		OAuth2AuthenticationToken authentication = signedIn();
		store(authentication, NOW.plus(Duration.ofHours(7)));

		assertThat(access.token(authentication)).isEqualTo("ghu_secret");
	}

	@Test
	void aGoneTokenMeansSignInAgain() {
		assertThatThrownBy(() -> access.token(signedIn())).isInstanceOf(ApiException.class)
				.hasFieldOrPropertyWithValue("statusCode", HttpStatus.UNAUTHORIZED)
				.hasMessageContaining("gone");
	}

	@Test
	void anExpiredTokenMeansSignInAgain() {
		OAuth2AuthenticationToken authentication = signedIn();
		store(authentication, NOW.minusSeconds(1));

		assertThatThrownBy(() -> access.token(authentication)).isInstanceOf(ApiException.class)
				.hasFieldOrPropertyWithValue("statusCode", HttpStatus.UNAUTHORIZED)
				.hasMessageContaining("expired");
	}

	@Test
	void anAuthenticationThatIsNotAGitHubSignInHasNoToken() {
		assertThatThrownBy(() -> access.token(new TestingAuthenticationToken("x", "y")))
				.isInstanceOf(ApiException.class)
				.hasFieldOrPropertyWithValue("statusCode", HttpStatus.UNAUTHORIZED);
	}
}
