package cz.cvut.pmassistant.tenant;

import java.time.Clock;

import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;

import cz.cvut.pmassistant.tenant.persistence.AppUser;
import cz.cvut.pmassistant.tenant.persistence.AppUserRepository;

/** Keeps one {@link AppUser} per GitHub account, found by the numeric GitHub id. */
@Service
public class UserAccounts {

	private final AppUserRepository users;
	private final Clock clock;

	UserAccounts(AppUserRepository users, Clock clock) {
		this.users = users;
		this.clock = clock;
	}

	/**
	 * Called at every sign-in: creates the user the first time and refreshes login, name and avatar later,
	 * so a renamed GitHub account stays the same user.
	 */
	@Transactional
	public CurrentUser signIn(long githubUserId, String login, String name, String avatarUrl) {
		AppUser user = users.findByGithubUserId(githubUserId).orElse(null);
		if (user == null) {
			user = AppUser.signedUp(githubUserId, login, name, avatarUrl, clock.instant());
		}
		else {
			user.signedIn(login, name, avatarUrl, clock.instant());
		}
		users.save(user);
		return new CurrentUser(user.getId(), githubUserId, user.getLogin());
	}
}
