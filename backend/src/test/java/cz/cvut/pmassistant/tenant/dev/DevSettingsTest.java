package cz.cvut.pmassistant.tenant.dev;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;

import java.nio.file.Path;

import org.junit.jupiter.api.Test;

/** The dev settings: off when blank, parsed when complete, a clear error when wrong. */
class DevSettingsTest {

	@Test
	void aBlankSettingSwitchesTheBootstrapOff() {
		assertThat(DevSettings.of("", "ada", "11", "cvut-team/pm", "roles.yaml")).isEmpty();
		assertThat(DevSettings.of("5001", " ", "11", "cvut-team/pm", "roles.yaml")).isEmpty();
		assertThat(DevSettings.of("5001", "ada", null, "cvut-team/pm", "roles.yaml")).isEmpty();
		assertThat(DevSettings.of("5001", "ada", "11", "", "roles.yaml")).isEmpty();
	}

	@Test
	void completeSettingsAreParsed() {
		DevSettings settings = DevSettings.of(" 5001 ", "ada", "11", "cvut-team/pm-assistant", "roles.yaml")
				.orElseThrow();

		assertThat(settings).isEqualTo(new DevSettings(5001, "ada", 11, "cvut-team", "pm-assistant",
				Path.of("roles.yaml")));
	}

	@Test
	void aWrongValueIsReportedByItsName() {
		assertThatThrownBy(() -> DevSettings.of("abc", "ada", "11", "cvut-team/pm", "roles.yaml"))
				.isInstanceOf(IllegalArgumentException.class).hasMessageContaining("DEV_USER_GITHUB_ID");
		assertThatThrownBy(() -> DevSettings.of("5001", "ada", "eleven", "cvut-team/pm", "roles.yaml"))
				.isInstanceOf(IllegalArgumentException.class).hasMessageContaining("DEV_INSTALLATION_ID");
		assertThatThrownBy(() -> DevSettings.of("5001", "ada", "11", "just-a-name", "roles.yaml"))
				.isInstanceOf(IllegalArgumentException.class).hasMessageContaining("owner/name");
	}
}
