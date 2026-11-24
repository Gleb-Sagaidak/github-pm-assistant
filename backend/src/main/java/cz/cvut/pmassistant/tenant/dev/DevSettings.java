package cz.cvut.pmassistant.tenant.dev;

import java.nio.file.Path;
import java.util.Optional;

/**
 * What the development bootstrap needs to know: who the team lead is, which installation and which repository to
 * use, and where the label roles are written down.
 *
 * @param labelRolesFile YAML file with the roles of the labels; may not exist
 */
record DevSettings(long userGithubId, String userLogin, long installationId, String owner, String repo,
		Path labelRolesFile) {

	/**
	 * @param repository {@code owner/name}
	 * @return empty when any of the four settings is left blank: the bootstrap is then simply off
	 * @throws IllegalArgumentException if a setting is filled in wrongly
	 */
	static Optional<DevSettings> of(String userGithubId, String userLogin, String installationId, String repository,
			String labelRolesFile) {
		if (isBlank(userGithubId) || isBlank(userLogin) || isBlank(installationId) || isBlank(repository)) {
			return Optional.empty();
		}
		String[] parts = repository.strip().split("/");
		if (parts.length != 2 || parts[0].isBlank() || parts[1].isBlank()) {
			throw new IllegalArgumentException("DEV_REPO must look like owner/name, not '" + repository + "'");
		}
		return Optional.of(new DevSettings(number("DEV_USER_GITHUB_ID", userGithubId), userLogin.strip(),
				number("DEV_INSTALLATION_ID", installationId), parts[0], parts[1], Path.of(labelRolesFile)));
	}

	private static boolean isBlank(String value) {
		return value == null || value.isBlank();
	}

	private static long number(String setting, String value) {
		try {
			return Long.parseLong(value.strip());
		}
		catch (NumberFormatException e) {
			throw new IllegalArgumentException(setting + " must be a number, not '" + value + "'");
		}
	}
}
