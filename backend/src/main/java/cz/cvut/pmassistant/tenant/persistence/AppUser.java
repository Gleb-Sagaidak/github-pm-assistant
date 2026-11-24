package cz.cvut.pmassistant.tenant.persistence;

import java.time.Instant;
import java.util.UUID;

import jakarta.persistence.Column;
import jakarta.persistence.Entity;
import jakarta.persistence.Id;
import jakarta.persistence.Table;

/**
 * A team lead who signed in with GitHub. Identified by the numeric GitHub id; the login, name and avatar are a
 * display cache refreshed at every sign-in.
 */
@Entity
@Table(name = "app_user")
public class AppUser {

	@Id
	private UUID id;

	@Column(name = "github_user_id", nullable = false, unique = true)
	private long githubUserId;

	@Column(nullable = false)
	private String login;

	private String name;

	@Column(name = "avatar_url")
	private String avatarUrl;

	@Column(name = "created_at", nullable = false)
	private Instant createdAt;

	@Column(name = "last_login_at", nullable = false)
	private Instant lastLoginAt;

	protected AppUser() {
		// for JPA
	}

	/** A user seen for the first time. */
	public static AppUser signedUp(long githubUserId, String login, String name, String avatarUrl, Instant now) {
		AppUser user = new AppUser();
		user.id = UUID.randomUUID();
		user.githubUserId = githubUserId;
		user.createdAt = now;
		user.signedIn(login, name, avatarUrl, now);
		return user;
	}

	/** A later sign-in: refreshes what GitHub may have changed. */
	public void signedIn(String login, String name, String avatarUrl, Instant now) {
		this.login = login;
		this.name = name;
		this.avatarUrl = avatarUrl;
		this.lastLoginAt = now;
	}

	public UUID getId() {
		return id;
	}

	public long getGithubUserId() {
		return githubUserId;
	}

	public String getLogin() {
		return login;
	}

	public String getName() {
		return name;
	}

	public String getAvatarUrl() {
		return avatarUrl;
	}

	public Instant getCreatedAt() {
		return createdAt;
	}

	public Instant getLastLoginAt() {
		return lastLoginAt;
	}
}
