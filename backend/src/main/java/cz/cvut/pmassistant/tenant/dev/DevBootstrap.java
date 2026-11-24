package cz.cvut.pmassistant.tenant.dev;

import java.util.Optional;
import java.util.UUID;

import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.beans.factory.annotation.Value;
import org.springframework.boot.ApplicationArguments;
import org.springframework.boot.ApplicationRunner;
import org.springframework.context.annotation.Profile;
import org.springframework.stereotype.Component;

/**
 * At startup in the {@code dev} profile: creates the team lead, installation and workspace of the test repository
 * from the {@code DEV_*} settings, if they are given and not there yet. Without the settings it does nothing,
 * and in any other profile the bean does not exist. A failure (GitHub not reachable, wrong id) is logged and does
 * not stop the application.
 */
@Component
@Profile("dev")
class DevBootstrap implements ApplicationRunner {

	private static final Logger log = LoggerFactory.getLogger(DevBootstrap.class);

	private final DevWorkspaceSeeder seeder;
	private final String userGithubId;
	private final String userLogin;
	private final String installationId;
	private final String repository;
	private final String labelRolesFile;

	DevBootstrap(DevWorkspaceSeeder seeder, @Value("${app.dev.user-github-id:}") String userGithubId,
			@Value("${app.dev.user-login:}") String userLogin,
			@Value("${app.dev.installation-id:}") String installationId, @Value("${app.dev.repo:}") String repository,
			@Value("${app.dev.label-roles-file:dev-label-roles.yaml}") String labelRolesFile) {
		this.seeder = seeder;
		this.userGithubId = userGithubId;
		this.userLogin = userLogin;
		this.installationId = installationId;
		this.repository = repository;
		this.labelRolesFile = labelRolesFile;
	}

	@Override
	public void run(ApplicationArguments args) {
		try {
			Optional<DevSettings> settings = DevSettings.of(userGithubId, userLogin, installationId, repository,
					labelRolesFile);
			if (settings.isEmpty()) {
				log.info("Dev bootstrap is off: set DEV_USER_GITHUB_ID, DEV_USER_LOGIN, DEV_INSTALLATION_ID and "
						+ "DEV_REPO to get a workspace for the test repository at startup");
				return;
			}
			UUID workspaceId = seeder.seed(settings.get());
			log.info("Dev workspace {} is ready", workspaceId);
		}
		catch (RuntimeException e) {
			log.warn("Dev bootstrap failed: {}", e.getMessage());
		}
	}
}
