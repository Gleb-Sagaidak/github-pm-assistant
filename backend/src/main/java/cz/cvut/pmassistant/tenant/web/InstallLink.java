package cz.cvut.pmassistant.tenant.web;

/** The page on GitHub where a team lead installs the App on their account. */
final class InstallLink {

	private InstallLink() {
	}

	/**
	 * @param slugOrUrl the slug of the App ({@code pm-assistant}); a whole App page URL is accepted too, because
	 *                  that is easy to paste into the settings by mistake
	 */
	static String forApp(String slugOrUrl) {
		String trimmed = slugOrUrl.strip();
		while (trimmed.endsWith("/")) {
			trimmed = trimmed.substring(0, trimmed.length() - 1);
		}
		String slug = trimmed.substring(trimmed.lastIndexOf('/') + 1);
		return "https://github.com/apps/" + slug + "/installations/new";
	}
}
