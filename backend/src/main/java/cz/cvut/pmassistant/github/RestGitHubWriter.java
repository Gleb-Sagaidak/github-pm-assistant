package cz.cvut.pmassistant.github;

import java.net.URLEncoder;
import java.nio.charset.StandardCharsets;
import java.util.List;
import java.util.Map;
import java.util.regex.Pattern;

import org.springframework.core.ParameterizedTypeReference;
import org.springframework.http.HttpMethod;

import cz.cvut.pmassistant.github.http.GitHubApiException;
import cz.cvut.pmassistant.github.http.GitHubHttp;
import cz.cvut.pmassistant.github.http.GitHubResponse;
import cz.cvut.pmassistant.github.model.RepoRef;

/**
 * {@link GitHubWriter} on top of the REST API. One instance serves one installation, with a token narrowed to
 * writing issues. The answers GitHub sends are not read: the executor looks at the issue itself when it needs to.
 */
public class RestGitHubWriter implements GitHubWriter {

	private static final ParameterizedTypeReference<Void> NO_BODY = new ParameterizedTypeReference<>() {
	};

	/** GitHub logins; anything else must never end up in a request body, let alone a path. */
	private static final Pattern SAFE_LOGIN = Pattern.compile("[A-Za-z0-9-]+");

	private final GitHubHttp http;

	public RestGitHubWriter(GitHubHttp http) {
		this.http = http;
	}

	@Override
	public String addLabels(RepoRef repo, int issueNumber, List<String> names) {
		return send(HttpMethod.POST, issuePath(repo, issueNumber) + "/labels", Map.of("labels", List.copyOf(names)));
	}

	@Override
	public String removeLabel(RepoRef repo, int issueNumber, String name) {
		String path = issuePath(repo, issueNumber) + "/labels/" + encode(name);
		try {
			return send(HttpMethod.DELETE, path, null);
		}
		catch (GitHubApiException.NotFound e) {
			// The issue does not carry the label (any more): what was asked for is true already.
			return e.requestId();
		}
	}

	@Override
	public String addAssignees(RepoRef repo, int issueNumber, List<String> logins) {
		return send(HttpMethod.POST, issuePath(repo, issueNumber) + "/assignees", assignees(logins));
	}

	@Override
	public String removeAssignees(RepoRef repo, int issueNumber, List<String> logins) {
		return send(HttpMethod.DELETE, issuePath(repo, issueNumber) + "/assignees", assignees(logins));
	}

	private String send(HttpMethod method, String path, Object body) {
		GitHubResponse<Void> response = http.exchange(method, path, body, NO_BODY);
		return response.headers().getFirst("x-github-request-id");
	}

	private static Map<String, List<String>> assignees(List<String> logins) {
		for (String login : logins) {
			if (login == null || !SAFE_LOGIN.matcher(login).matches()) {
				throw new IllegalArgumentException("Unsafe user login: " + login);
			}
		}
		return Map.of("assignees", List.copyOf(logins));
	}

	private static String issuePath(RepoRef repo, int issueNumber) {
		return RestGitHubReader.repoPath(repo) + "/issues/" + issueNumber;
	}

	/** A label name as one path segment: {@code type/bug} must not become two, nor a space end the path. */
	private static String encode(String name) {
		return URLEncoder.encode(name, StandardCharsets.UTF_8).replace("+", "%20");
	}
}
