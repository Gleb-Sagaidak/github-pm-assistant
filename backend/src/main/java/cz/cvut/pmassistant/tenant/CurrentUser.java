package cz.cvut.pmassistant.tenant;

import java.util.UUID;

import org.springframework.security.core.Authentication;
import org.springframework.security.oauth2.core.user.OAuth2User;

/**
 * The signed-in team lead, as controllers and services see them. Built from the principal that
 * {@code SignInUserService} prepared at sign-in, so reading it costs no database query.
 *
 * @param appUserId    our id of the user ({@code app_user.id})
 * @param githubUserId the stable numeric GitHub id
 * @param login        the login at the time of sign-in; a display value, it can be renamed later
 */
public record CurrentUser(UUID appUserId, long githubUserId, String login) {

	/** Name of the principal attribute that carries {@code app_user.id}. */
	public static final String APP_USER_ID_ATTRIBUTE = "app_user_id";

	/**
	 * @throws IllegalStateException if the authentication did not come from our GitHub sign-in
	 */
	public static CurrentUser from(Authentication authentication) {
		if (authentication != null && authentication.getPrincipal() instanceof OAuth2User principal
				&& principal.getAttribute(APP_USER_ID_ATTRIBUTE) instanceof UUID appUserId
				&& principal.getAttribute("id") instanceof Number githubId
				&& principal.getAttribute("login") instanceof String login) {
			return new CurrentUser(appUserId, githubId.longValue(), login);
		}
		throw new IllegalStateException("Not signed in through GitHub");
	}
}
