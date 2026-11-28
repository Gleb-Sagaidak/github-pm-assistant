package cz.cvut.pmassistant.github;

import static com.github.tomakehurst.wiremock.client.WireMock.aResponse;
import static com.github.tomakehurst.wiremock.client.WireMock.delete;
import static com.github.tomakehurst.wiremock.client.WireMock.deleteRequestedFor;
import static com.github.tomakehurst.wiremock.client.WireMock.equalTo;
import static com.github.tomakehurst.wiremock.client.WireMock.equalToJson;
import static com.github.tomakehurst.wiremock.client.WireMock.post;
import static com.github.tomakehurst.wiremock.client.WireMock.postRequestedFor;
import static com.github.tomakehurst.wiremock.client.WireMock.urlEqualTo;
import static com.github.tomakehurst.wiremock.core.WireMockConfiguration.wireMockConfig;
import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;

import java.time.Clock;
import java.time.Instant;
import java.time.ZoneOffset;
import java.util.List;

import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.extension.RegisterExtension;

import com.github.tomakehurst.wiremock.client.ResponseDefinitionBuilder;
import com.github.tomakehurst.wiremock.junit5.WireMockExtension;

import cz.cvut.pmassistant.github.http.GitHubApiException;
import cz.cvut.pmassistant.github.http.GitHubHttp;
import cz.cvut.pmassistant.github.http.RetryExecutor;
import cz.cvut.pmassistant.github.model.RepoRef;

/** The four writes against a stubbed GitHub: paths, bodies, encoding, the request id, and what is an error. */
class RestGitHubWriterTest {

	private static final RepoRef REPO = new RepoRef(4242, "cvut-team", "pm-assistant");
	private static final String ISSUE = "/repos/cvut-team/pm-assistant/issues/12";

	@RegisterExtension
	static WireMockExtension github = WireMockExtension.newInstance()
			.options(wireMockConfig().dynamicPort())
			.build();

	private RestGitHubWriter writer() {
		GitHubHttp http = new GitHubHttp(github.baseUrl(), "2026-03-10", () -> "tok",
				Clock.fixed(Instant.EPOCH, ZoneOffset.UTC), RetryExecutor.noRetry());
		return new RestGitHubWriter(http);
	}

	private static ResponseDefinitionBuilder ok(int status, String requestId) {
		return aResponse().withStatus(status).withHeader("Content-Type", "application/json")
				.withHeader("x-github-request-id", requestId).withBody("[]");
	}

	@Test
	void labelsAreAddedWithOneRequestAndItsIdComesBack() {
		github.stubFor(post(urlEqualTo(ISSUE + "/labels")).willReturn(ok(200, "REQ-1")));

		String requestId = writer().addLabels(REPO, 12, List.of("bug", "area: backend"));

		assertThat(requestId).isEqualTo("REQ-1");
		github.verify(postRequestedFor(urlEqualTo(ISSUE + "/labels")).withHeader("Authorization", equalTo("Bearer tok"))
				.withRequestBody(equalToJson("{\"labels\":[\"bug\",\"area: backend\"]}")));
	}

	@Test
	void aLabelNameIsOnePathSegmentWhateverItContains() {
		github.stubFor(delete(urlEqualTo(ISSUE + "/labels/type%2Fbug")).willReturn(ok(200, "REQ-2")));
		github.stubFor(delete(urlEqualTo(ISSUE + "/labels/good%20first%20issue")).willReturn(ok(200, "REQ-3")));

		assertThat(writer().removeLabel(REPO, 12, "type/bug")).isEqualTo("REQ-2");
		assertThat(writer().removeLabel(REPO, 12, "good first issue")).isEqualTo("REQ-3");
	}

	@Test
	void removingALabelTheIssueDoesNotHaveIsNotAnError() {
		github.stubFor(delete(urlEqualTo(ISSUE + "/labels/bug")).willReturn(aResponse().withStatus(404)
				.withHeader("x-github-request-id", "REQ-4").withHeader("Content-Type", "application/json")
				.withBody("{\"message\":\"Label does not exist\"}")));

		assertThat(writer().removeLabel(REPO, 12, "bug")).isEqualTo("REQ-4");
	}

	@Test
	void assigneesAreAddedAndRemovedWithTheirLoginsInTheBody() {
		github.stubFor(post(urlEqualTo(ISSUE + "/assignees")).willReturn(ok(201, "REQ-5")));
		github.stubFor(delete(urlEqualTo(ISSUE + "/assignees")).willReturn(ok(200, "REQ-6")));

		assertThat(writer().addAssignees(REPO, 12, List.of("alice"))).isEqualTo("REQ-5");
		assertThat(writer().removeAssignees(REPO, 12, List.of("alice"))).isEqualTo("REQ-6");

		github.verify(postRequestedFor(urlEqualTo(ISSUE + "/assignees"))
				.withRequestBody(equalToJson("{\"assignees\":[\"alice\"]}")));
		github.verify(deleteRequestedFor(urlEqualTo(ISSUE + "/assignees"))
				.withRequestBody(equalToJson("{\"assignees\":[\"alice\"]}")));
	}

	@Test
	void aRefusalOfGitHubIsAnException() {
		github.stubFor(post(urlEqualTo(ISSUE + "/labels")).willReturn(aResponse().withStatus(403)
				.withHeader("x-github-request-id", "REQ-7").withHeader("Content-Type", "application/json")
				.withBody("{\"message\":\"Resource not accessible by integration\"}")));

		assertThatThrownBy(() -> writer().addLabels(REPO, 12, List.of("bug")))
				.isInstanceOfSatisfying(GitHubApiException.class, e -> {
					assertThat(e.status()).isEqualTo(403);
					assertThat(e.requestId()).isEqualTo("REQ-7");
				});
	}

	@Test
	void aLoginThatCouldBreakTheRequestIsRefusedBeforeAnythingIsSent() {
		assertThatThrownBy(() -> writer().addAssignees(REPO, 12, List.of("alice\",\"admin")))
				.isInstanceOf(IllegalArgumentException.class);
		assertThatThrownBy(() -> writer().removeAssignees(REPO, 12, List.of("../x")))
				.isInstanceOf(IllegalArgumentException.class);
		assertThatThrownBy(() -> writer().addLabels(new RepoRef(1, "evil/../x", "y"), 12, List.of("bug")))
				.isInstanceOf(IllegalArgumentException.class);

		assertThat(github.getAllServeEvents()).isEmpty();
	}
}
