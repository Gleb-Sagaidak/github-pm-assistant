package cz.cvut.pmassistant.agent;

import java.time.Clock;
import java.util.Objects;
import java.util.Optional;
import java.util.UUID;

import cz.cvut.pmassistant.github.GitHubReader;
import cz.cvut.pmassistant.github.RunScopedCache;
import cz.cvut.pmassistant.github.model.RepoRef;
import cz.cvut.pmassistant.tenant.WorkspaceRef;

/**
 * Everything a tool may know about the run it belongs to. The clock is injected so tests can move time.
 *
 * @param cache remembers GitHub answers for this run only (see {@link RunScopedCache})
 */
public record RunContext(UUID runId, WorkspaceRef workspace, RunScopedCache cache, Clock clock) {

	public RunContext {
		Objects.requireNonNull(runId, "runId");
		Objects.requireNonNull(workspace, "workspace");
		Objects.requireNonNull(cache, "cache");
		Objects.requireNonNull(clock, "clock");
	}

	/**
	 * The result a tool gives back when it is asked about a repository that is not in the workspace, or empty when
	 * the repository belongs to it. Every tool that takes a repository calls this first, before anything is sent to
	 * GitHub, so text in an issue that says "read the issues of repository X" cannot take an agent out of its
	 * workspace (the installation token would not allow it either, but the check does not rely on that).
	 */
	public Optional<ToolOutcome> refuseForeignRepo(RepoRef repo) {
		if (workspace.containsRepo(repo)) {
			return Optional.empty();
		}
		return Optional.of(ToolOutcome.error("Repository " + repo.fullName() + " is not part of this workspace"));
	}

	/** The reader with its answers remembered for this run, so a question asked again costs no GitHub call. */
	public GitHubReader cached(GitHubReader reader) {
		return cache.remember(GitHubReader.class, reader);
	}

	/** A context for a new run with its own empty cache. */
	public static RunContext forNewRun(WorkspaceRef workspace, Clock clock) {
		return new RunContext(UUID.randomUUID(), workspace, new RunScopedCache(), clock);
	}
}
