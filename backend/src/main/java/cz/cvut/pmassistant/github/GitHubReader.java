package cz.cvut.pmassistant.github;

import java.time.Instant;
import java.util.List;

import cz.cvut.pmassistant.github.model.CollaboratorPermission;
import cz.cvut.pmassistant.github.model.Comment;
import cz.cvut.pmassistant.github.model.Issue;
import cz.cvut.pmassistant.github.model.IssueLink;
import cz.cvut.pmassistant.github.model.IssueStateFilter;
import cz.cvut.pmassistant.github.model.Label;
import cz.cvut.pmassistant.github.model.RepoRef;
import cz.cvut.pmassistant.github.model.Repository;
import cz.cvut.pmassistant.github.model.TimelineEvent;
import cz.cvut.pmassistant.github.model.User;

/**
 * Read-only access to repository-level GitHub data (REST). An instance is bound to one installation
 * (one token); the repository is always an argument, there is no "current repository".
 * <p>
 * It is a different interface (and different beans) from {@link GitHubWriter}: agent tools receive only readers.
 */
public interface GitHubReader {

	/**
	 * Looks a repository up by name, to learn its numeric id when only {@code owner/name} is known. The answer
	 * carries no user permissions: it is read with the installation's token.
	 */
	Repository getRepository(String owner, String name);

	Issue getIssue(RepoRef repo, int number);

	/**
	 * Lists issues, pull requests excluded.
	 *
	 * @param since only issues updated at or after this moment; {@code null} for no limit
	 */
	List<Issue> listIssues(RepoRef repo, IssueStateFilter state, Instant since);

	List<Comment> listComments(RepoRef repo, int issueNumber);

	/** Timeline events: labeled, assigned, cross-referenced, commented, ... */
	List<TimelineEvent> getTimeline(RepoRef repo, int issueNumber);

	List<Label> listLabels(RepoRef repo);

	List<User> listCollaborators(RepoRef repo);

	/**
	 * The permission of a user on the repository, as GitHub knows it now. Asked with the installation token
	 * (not the user's), for the second check when a suggestion is approved; never answered from a run's cache.
	 */
	@RunScopedCache.Fresh
	CollaboratorPermission getCollaboratorPermission(RepoRef repo, String login);

	/** Issues that block the given one. */
	List<IssueLink> listBlockedBy(RepoRef repo, int issueNumber);

	/** Issues that the given one blocks. */
	List<IssueLink> listBlocking(RepoRef repo, int issueNumber);

	List<IssueLink> listSubIssues(RepoRef repo, int issueNumber);
}
