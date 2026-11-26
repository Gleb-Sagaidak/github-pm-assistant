package cz.cvut.pmassistant.api;

import static org.hamcrest.Matchers.containsString;
import static org.springframework.security.test.web.servlet.request.SecurityMockMvcRequestPostProcessors.oauth2Login;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.get;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.jsonPath;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.status;

import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.webmvc.test.autoconfigure.WebMvcTest;
import org.springframework.context.annotation.Import;
import org.springframework.http.HttpStatus;
import org.springframework.test.context.ActiveProfiles;
import org.springframework.test.web.servlet.MockMvc;
import org.springframework.web.bind.annotation.GetMapping;
import org.springframework.web.bind.annotation.RestController;

import cz.cvut.pmassistant.github.http.GitHubApiException;

/** Failed requests become problem details: an ApiException with its own status and detail, a GitHub failure 502. */
@WebMvcTest(ApiExceptionHandlerTest.FailingController.class)
@Import(ApiExceptionHandlerTest.FailingController.class)
@ActiveProfiles("test")
class ApiExceptionHandlerTest {

	@RestController
	static class FailingController {

		@GetMapping("/refused")
		String refused() {
			throw new ApiException(HttpStatus.CONFLICT, "A repository is already in a workspace", "for the log")
					.with("reason", "REPOSITORY_TAKEN");
		}

		@GetMapping("/hidden")
		String hidden() {
			throw ApiException.notFound("Workspace 42 belongs to bob");
		}

		@GetMapping("/github")
		String github() {
			throw new GitHubApiException("boom", "GET", "/repos/x/y/issues/13", 500, "r1", null);
		}
	}

	@Autowired
	MockMvc mvc;

	@Test
	void aRefusalKeepsItsStatusItsDetailAndItsReason() throws Exception {
		mvc.perform(get("/refused").with(oauth2Login())).andExpect(status().isConflict())
				.andExpect(jsonPath("$.detail").value("A repository is already in a workspace"))
				.andExpect(jsonPath("$.reason").value("REPOSITORY_TAKEN"));
	}

	@Test
	void somethingNotFoundTellsNothingMoreThanThat() throws Exception {
		mvc.perform(get("/hidden").with(oauth2Login())).andExpect(status().isNotFound())
				.andExpect(jsonPath("$.detail").value("Not found"));
	}

	@Test
	void aFailureOfGitHubIsABadGateway() throws Exception {
		mvc.perform(get("/github").with(oauth2Login())).andExpect(status().isBadGateway())
				.andExpect(jsonPath("$.detail").value(containsString("GitHub could not be reached")));
	}
}
