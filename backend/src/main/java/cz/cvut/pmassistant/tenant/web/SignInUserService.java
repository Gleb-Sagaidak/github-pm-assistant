package cz.cvut.pmassistant.tenant.web;

import java.util.HashMap;
import java.util.Map;

import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.security.oauth2.client.userinfo.DefaultOAuth2UserService;
import org.springframework.security.oauth2.client.userinfo.OAuth2UserRequest;
import org.springframework.security.oauth2.client.userinfo.OAuth2UserService;
import org.springframework.security.oauth2.core.OAuth2AuthenticationException;
import org.springframework.security.oauth2.core.user.DefaultOAuth2User;
import org.springframework.security.oauth2.core.user.OAuth2User;
import org.springframework.stereotype.Component;

import cz.cvut.pmassistant.tenant.CurrentUser;
import cz.cvut.pmassistant.tenant.UserAccounts;

/**
 * Runs at every GitHub sign-in: lets Spring load the GitHub profile, stores or refreshes the matching
 * {@code app_user} and returns a principal that also carries our user id.
 */
@Component
public class SignInUserService implements OAuth2UserService<OAuth2UserRequest, OAuth2User> {

	private final OAuth2UserService<OAuth2UserRequest, OAuth2User> githubProfile;
	private final UserAccounts accounts;

	@Autowired
	SignInUserService(UserAccounts accounts) {
		this(new DefaultOAuth2UserService(), accounts);
	}

	/**
	 * @param githubProfile loads the profile from GitHub (Spring's default service in production)
	 */
	public SignInUserService(OAuth2UserService<OAuth2UserRequest, OAuth2User> githubProfile,
			UserAccounts accounts) {
		this.githubProfile = githubProfile;
		this.accounts = accounts;
	}

	@Override
	public OAuth2User loadUser(OAuth2UserRequest request) throws OAuth2AuthenticationException {
		OAuth2User profile = githubProfile.loadUser(request);
		Map<String, Object> attributes = new HashMap<>(profile.getAttributes());
		long githubUserId = ((Number) attributes.get("id")).longValue();
		CurrentUser user = accounts.signIn(githubUserId, (String) attributes.get("login"),
				(String) attributes.get("name"), (String) attributes.get("avatar_url"));
		attributes.put(CurrentUser.APP_USER_ID_ATTRIBUTE, user.appUserId());
		return new DefaultOAuth2User(profile.getAuthorities(), attributes, "id");
	}
}
