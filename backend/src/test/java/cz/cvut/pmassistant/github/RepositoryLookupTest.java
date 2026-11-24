package cz.cvut.pmassistant.github;

import static com.github.tomakehurst.wiremock.client.WireMock.aResponse;
import static com.github.tomakehurst.wiremock.client.WireMock.equalTo;
import static com.github.tomakehurst.wiremock.client.WireMock.get;
import static com.github.tomakehurst.wiremock.client.WireMock.getRequestedFor;
import static com.github.tomakehurst.wiremock.client.WireMock.urlPathEqualTo;
import static com.github.tomakehurst.wiremock.core.WireMockConfiguration.wireMockConfig;
import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.times;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.when;

import java.time.Clock;
import java.time.Instant;
import java.time.ZoneOffset;

import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.extension.RegisterExtension;

import com.github.tomakehurst.wiremock.junit5.WireMockExtension;

import cz.cvut.pmassistant.github.http.GitHubApiException;
import cz.cvut.pmassistant.github.http.GitHubHttp;
import cz.cvut.pmassistant.github.http.RetryExecutor;
import cz.cvut.pmassistant.github.model.Repository;

/** A repository found by its name: the id comes from GitHub, and the name never reaches a request unchecked. */
class RepositoryLookupTest {

	@RegisterExtension
	static WireMockExtension github = WireMockExtension.newInstance()
			.options(wireMockConfig().dynamicPort())
			.build();

	private RestGitHubReader reader() {
		GitHubHttp http = new GitHubHttp(github.baseUrl(), "2026-03-10", () -> "ghs_install",
				Clock.fixed(Instant.EPOCH, ZoneOffset.UTC), RetryExecutor.noRetry());
		return new RestGitHubReader(http);
	}

	@Test
	void theRepositoryIsReadWithTheInstallationToken() {
		github.stubFor(get(urlPathEqualTo("/repos/cvut-team/pm-assistant")).willReturn(aResponse().withStatus(200)
				.withHeader("Content-Type", "application/json").withBody(Fixtures.read("repository.json"))));

		Repository repository = reader().getRepository("cvut-team", "pm-assistant");

		assertThat(repository.id()).isEqualTo(4242);
		assertThat(repository.owner().login()).isEqualTo("cvut-team");
		assertThat(repository.permissions()).as("no user permissions with an installation token").isNull();
		github.verify(getRequestedFor(urlPathEqualTo("/repos/cvut-team/pm-assistant"))
				.withHeader("Authorization", equalTo("Bearer ghs_install")));
	}

	@Test
	void aRepositoryTheInstallationCannotSeeIsNotFound() {
		github.stubFor(get(urlPathEqualTo("/repos/cvut-team/secret"))
				.willReturn(aResponse().withStatus(404).withBody("{\"message\":\"Not Found\"}")));

		assertThatThrownBy(() -> reader().getRepository("cvut-team", "secret"))
				.isInstanceOf(GitHubApiException.NotFound.class);
	}

	@Test
	void anUnsafeNameIsRefusedBeforeAnyRequest() {
		assertThatThrownBy(() -> reader().getRepository("cvut-team", "../orgs/x"))
				.isInstanceOf(IllegalArgumentException.class);
		assertThat(github.getAllServeEvents()).isEmpty();
	}

	@Test
	void withinOneRunTheSameNameIsAskedOnlyOnceWhateverTheCase() {
		GitHubReader delegate = mock(GitHubReader.class);
		Repository found = new Repository(4242, "pm-assistant", "cvut-team/pm-assistant", null, false, null);
		when(delegate.getRepository("cvut-team", "pm-assistant")).thenReturn(found);
		CachingGitHubReader cached = new CachingGitHubReader(delegate, new RunScopedCache());

		assertThat(cached.getRepository("cvut-team", "pm-assistant")).isSameAs(found);
		assertThat(cached.getRepository("CVUT-Team", "PM-Assistant")).isSameAs(found);

		verify(delegate, times(1)).getRepository("cvut-team", "pm-assistant");
	}
}
