package cz.cvut.pmassistant.tenant;

import java.time.Clock;
import java.time.Instant;

import org.springframework.context.annotation.Lazy;
import org.springframework.http.HttpStatus;
import org.springframework.security.core.Authentication;
import org.springframework.security.oauth2.client.OAuth2AuthorizedClient;
import org.springframework.security.oauth2.client.OAuth2AuthorizedClientService;
import org.springframework.security.oauth2.client.authentication.OAuth2AuthenticationToken;
import org.springframework.stereotype.Component;

import cz.cvut.pmassistant.api.ApiException;
import cz.cvut.pmassistant.github.GitHubClients;
import cz.cvut.pmassistant.github.GitHubUserClient;

/**
 * Gives onboarding a GitHub client that acts with the signed-in user's own token. The token stays where Spring
 * Security keeps it, in the in-memory authorized-client service next to the session. It is read on every call
 * and never copied into the database or into a field here.
 */
@Component
public class UserGitHubAccess {

	private final OAuth2AuthorizedClientService authorizedClients;
	private final GitHubClients clients;
	private final Clock clock;

	UserGitHubAccess(OAuth2AuthorizedClientService authorizedClients, @Lazy GitHubClients clients, Clock clock) {
		this.authorizedClients = authorizedClients;
		this.clients = clients;
		this.clock = clock;
	}

	/**
	 * @throws ApiException 401 if the user's token is gone or expired (GitHub App user tokens live eight hours, and a
	 *                      restart empties the in-memory store): they must sign in again
	 */
	public GitHubUserClient clientFor(Authentication authentication) {
		token(authentication); // fail now, not in the middle of the first request
		return clients.userClientFor(() -> token(authentication));
	}

	String token(Authentication authentication) {
		if (!(authentication instanceof OAuth2AuthenticationToken oauth)) {
			throw signInAgain("Not signed in through GitHub");
		}
		OAuth2AuthorizedClient client = authorizedClients
				.loadAuthorizedClient(oauth.getAuthorizedClientRegistrationId(), oauth.getName());
		if (client == null) {
			throw signInAgain("The GitHub token of this session is gone");
		}
		Instant expiresAt = client.getAccessToken().getExpiresAt();
		if (expiresAt != null && !expiresAt.isAfter(clock.instant())) {
			throw signInAgain("The GitHub token of this session has expired");
		}
		return client.getAccessToken().getTokenValue();
	}

	private static ApiException signInAgain(String why) {
		return new ApiException(HttpStatus.UNAUTHORIZED, "Sign in with GitHub again", why);
	}
}
