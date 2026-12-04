package cz.cvut.pmassistant.github;

import java.util.List;

import cz.cvut.pmassistant.github.http.GitHubApiException;
import cz.cvut.pmassistant.github.model.RepoRef;

/**
 * Write access to GitHub: the four changes a suggestion can make to an issue. Every method returns the id GitHub
 * gave the request ({@code x-github-request-id}), which the audit log keeps; it is null only if there was none.
 * <p>
 * All of them are safe to repeat: adding what is there, or removing what is not, changes nothing. Each throws
 * {@link GitHubApiException} if GitHub refuses or cannot be reached, after the retries of the HTTP layer.
 * <p>
 * Only {@code ActionExecutor} may depend on this interface; it must not be injected anywhere else. An
 * architecture test fails the build if another class does.
 */
public interface GitHubWriter {

	/** Adds labels to an issue. A label that does not exist is created by GitHub: check before asking. */
	String addLabels(RepoRef repo, int issueNumber, List<String> names);

	/** Removes a label from an issue. A label the issue does not have is not an error. */
	String removeLabel(RepoRef repo, int issueNumber, String name);

	String addAssignees(RepoRef repo, int issueNumber, List<String> logins);

	String removeAssignees(RepoRef repo, int issueNumber, List<String> logins);
}
