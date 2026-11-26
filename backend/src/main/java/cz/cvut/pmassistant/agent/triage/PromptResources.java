package cz.cvut.pmassistant.agent.triage;

import java.io.IOException;
import java.io.InputStream;
import java.io.UncheckedIOException;
import java.nio.charset.StandardCharsets;

/** Reads the prompts that live as files in {@code src/main/resources/prompt}, not as strings in the code. */
final class PromptResources {

	private PromptResources() {
	}

	static String load(String resource) {
		try (InputStream stream = PromptResources.class.getResourceAsStream(resource)) {
			if (stream == null) {
				throw new IllegalStateException("Missing resource " + resource);
			}
			// A checkout on Windows may turn line ends into CRLF; a prompt must not depend on that.
			return new String(stream.readAllBytes(), StandardCharsets.UTF_8).replace("\r\n", "\n");
		}
		catch (IOException e) {
			throw new UncheckedIOException(e);
		}
	}
}
