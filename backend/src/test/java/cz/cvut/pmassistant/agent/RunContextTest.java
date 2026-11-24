package cz.cvut.pmassistant.agent;

import static org.assertj.core.api.Assertions.assertThat;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.verifyNoInteractions;
import static org.mockito.Mockito.when;

import java.time.Clock;
import java.time.Instant;
import java.time.ZoneOffset;
import java.util.List;
import java.util.Optional;
import java.util.Set;
import java.util.UUID;

import org.junit.jupiter.api.Test;

import cz.cvut.pmassistant.github.GitHubReader;
import cz.cvut.pmassistant.github.model.Label;
import cz.cvut.pmassistant.github.model.RepoRef;
import cz.cvut.pmassistant.llm.model.ToolSpec;
import cz.cvut.pmassistant.tenant.WorkspaceRef;

import tools.jackson.databind.JsonNode;
import tools.jackson.databind.json.JsonMapper;

/** A tool asked about a repository outside the workspace answers with an error and never calls GitHub. */
class RunContextTest {

	private static final RepoRef MINE = new RepoRef(4242, "cvut-team", "pm");
	private static final RepoRef FOREIGN = new RepoRef(9999, "someone", "else");
	private static final JsonMapper JSON = JsonMapper.builder().build();

	private final GitHubReader reader = mock(GitHubReader.class);
	private final RunContext context = RunContext.forNewRun(
			new WorkspaceRef(UUID.randomUUID(), 11, Set.of(MINE), null),
			Clock.fixed(Instant.parse("2026-11-24T10:00:00Z"), ZoneOffset.UTC));

	/** A read tool written the way the real ones will be: check the repository first, then ask GitHub. */
	private Tool listLabels() {
		return new Tool() {
			@Override
			public ToolSpec spec() {
				return new ToolSpec("list_labels", "Labels of a repository", JSON.readTree("{\"type\":\"object\"}"),
						false);
			}

			@Override
			public ToolOutcome execute(JsonNode arguments, RunContext context) {
				RepoRef repo = new RepoRef(arguments.path("id").asLong(), arguments.path("owner").asString(),
						arguments.path("name").asString());
				Optional<ToolOutcome> refusal = context.refuseForeignRepo(repo);
				if (refusal.isPresent()) {
					return refusal.get();
				}
				return ToolOutcome.ok(reader.listLabels(repo).toString());
			}
		};
	}

	@Test
	void aRepositoryOfTheWorkspaceIsAllowed() {
		assertThat(context.refuseForeignRepo(MINE)).isEmpty();
	}

	@Test
	void theRepositoryIsRecognizedByItsNumericIdEvenAfterARename() {
		assertThat(context.refuseForeignRepo(new RepoRef(4242, "cvut-team", "pm-renamed"))).isEmpty();
	}

	@Test
	void aRepositoryOutsideTheWorkspaceIsRefusedWithAnErrorForTheModel() {
		Optional<ToolOutcome> refusal = context.refuseForeignRepo(FOREIGN);

		assertThat(refusal).isPresent();
		assertThat(refusal.get().isError()).isTrue();
		assertThat(refusal.get().content()).contains("someone/else").contains("not part of this workspace");
	}

	@Test
	void aToolAskedAboutAForeignRepositoryNeverReachesGitHub() {
		ToolOutcome outcome = listLabels().execute(
				JSON.readTree("{\"id\":9999,\"owner\":\"someone\",\"name\":\"else\"}"), context);

		assertThat(outcome.isError()).isTrue();
		verifyNoInteractions(reader);
	}

	@Test
	void theSameToolReadsTheRepositoryOfTheWorkspace() {
		when(reader.listLabels(MINE)).thenReturn(List.of(new Label(1, "bug", "d73a4a", null)));

		ToolOutcome outcome = listLabels().execute(
				JSON.readTree("{\"id\":4242,\"owner\":\"cvut-team\",\"name\":\"pm\"}"), context);

		assertThat(outcome.isError()).isFalse();
		assertThat(outcome.content()).contains("bug");
	}
}
