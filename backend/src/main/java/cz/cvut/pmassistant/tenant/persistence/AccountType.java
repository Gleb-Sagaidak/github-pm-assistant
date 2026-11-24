package cz.cvut.pmassistant.tenant.persistence;

/** Kind of GitHub account an installation belongs to. */
public enum AccountType {
	ORGANIZATION, USER;

	/** From the {@code type} GitHub reports ({@code Organization} or {@code User}). */
	public static AccountType fromGitHub(String type) {
		return "Organization".equalsIgnoreCase(type) ? ORGANIZATION : USER;
	}
}
