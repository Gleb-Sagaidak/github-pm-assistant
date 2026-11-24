package cz.cvut.pmassistant.tenant.persistence;

import java.time.Instant;
import java.util.UUID;

import cz.cvut.pmassistant.github.model.Installation;

import jakarta.persistence.Column;
import jakarta.persistence.Entity;
import jakarta.persistence.EnumType;
import jakarta.persistence.Enumerated;
import jakarta.persistence.Id;
import jakarta.persistence.Table;

/**
 * An installation of the GitHub App on one account, as last seen. It is what gives a workspace its access
 * token; once GitHub reports it removed or suspended, workspaces on it cannot run agents.
 */
@Entity
@Table(name = "github_installation")
public class GitHubInstallation {

	@Id
	private UUID id;

	@Column(name = "github_installation_id", nullable = false, unique = true)
	private long githubInstallationId;

	@Column(name = "account_github_id", nullable = false)
	private long accountGithubId;

	@Column(name = "account_login", nullable = false)
	private String accountLogin;

	@Enumerated(EnumType.STRING)
	@Column(name = "account_type", nullable = false)
	private AccountType accountType;

	@Column(name = "repository_selection")
	private String repositorySelection;

	@Column(name = "suspended_at")
	private Instant suspendedAt;

	@Column(name = "removed_at")
	private Instant removedAt;

	@Column(name = "created_at", nullable = false)
	private Instant createdAt;

	@Column(name = "updated_at", nullable = false)
	private Instant updatedAt;

	protected GitHubInstallation() {
		// for JPA
	}

	/** An installation seen for the first time. */
	public static GitHubInstallation seen(Installation installation, Instant now) {
		GitHubInstallation entity = new GitHubInstallation();
		entity.id = UUID.randomUUID();
		entity.githubInstallationId = installation.id();
		entity.createdAt = now;
		entity.refresh(installation, now);
		return entity;
	}

	/** Takes over what GitHub reports now; an installation that is listed again is no longer removed. */
	public void refresh(Installation installation, Instant now) {
		this.accountGithubId = installation.account().id();
		this.accountLogin = installation.account().login();
		this.accountType = AccountType.fromGitHub(installation.account().type());
		this.repositorySelection = installation.repositorySelection();
		this.suspendedAt = installation.suspendedAt();
		this.removedAt = null;
		this.updatedAt = now;
	}

	/** GitHub no longer knows this installation (it answered 404 or 401 for its token). */
	public void markRemoved(Instant now) {
		this.removedAt = now;
		this.updatedAt = now;
	}

	/** Whether agents may act through this installation. */
	public boolean isUsable() {
		return removedAt == null && suspendedAt == null;
	}

	public UUID getId() {
		return id;
	}

	public long getGithubInstallationId() {
		return githubInstallationId;
	}

	public long getAccountGithubId() {
		return accountGithubId;
	}

	public String getAccountLogin() {
		return accountLogin;
	}

	public AccountType getAccountType() {
		return accountType;
	}

	public String getRepositorySelection() {
		return repositorySelection;
	}

	public Instant getSuspendedAt() {
		return suspendedAt;
	}

	public Instant getRemovedAt() {
		return removedAt;
	}
}
