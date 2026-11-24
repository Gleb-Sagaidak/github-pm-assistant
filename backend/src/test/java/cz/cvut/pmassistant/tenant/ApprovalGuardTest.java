package cz.cvut.pmassistant.tenant;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;
import static org.mockito.ArgumentMatchers.anyLong;
import static org.mockito.Mockito.doReturn;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.never;
import static org.mockito.Mockito.times;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.when;

import java.time.Clock;
import java.time.Duration;
import java.time.Instant;
import java.time.ZoneId;
import java.time.ZoneOffset;
import java.util.Set;
import java.util.UUID;

import org.junit.jupiter.api.Test;

import cz.cvut.pmassistant.github.GitHubClients;
import cz.cvut.pmassistant.github.GitHubReader;
import cz.cvut.pmassistant.github.http.GitHubApiException;
import cz.cvut.pmassistant.github.model.CollaboratorPermission;
import cz.cvut.pmassistant.github.model.RepoRef;
import cz.cvut.pmassistant.tenant.ApprovalGuard.Decision;
import cz.cvut.pmassistant.tenant.ApprovalGuard.Denial;

/** The owner of a workspace may approve only while GitHub says they are at least triage on the repository. */
class ApprovalGuardTest {

	private static final RepoRef PM = new RepoRef(4242, "cvut-team", "pm");
	private static final RepoRef OTHER = new RepoRef(9999, "someone", "else");
	private static final long INSTALLATION = 11;
	private static final CurrentUser ADA = new CurrentUser(UUID.randomUUID(), 5001, "ada");
	private static final WorkspaceRef WORKSPACE = new WorkspaceRef(UUID.randomUUID(), INSTALLATION, Set.of(PM), null);

	/** A clock that only moves when the test says so. */
	private static final class MovableClock extends Clock {

		private Instant now = Instant.parse("2026-11-24T10:00:00Z");

		void advance(Duration duration) {
			now = now.plus(duration);
		}

		@Override
		public ZoneId getZone() {
			return ZoneOffset.UTC;
		}

		@Override
		public Clock withZone(ZoneId zone) {
			return this;
		}

		@Override
		public Instant instant() {
			return now;
		}
	}

	private final GitHubClients clients = mock(GitHubClients.class);
	private final GitHubReader reader = mock(GitHubReader.class);
	private final MovableClock clock = new MovableClock();
	private final ApprovalGuard guard = new ApprovalGuard(clients, clock);

	private ApprovalGuardTest() {
		when(clients.readerFor(INSTALLATION)).thenReturn(reader);
	}

	private void githubSays(String permission, String roleName) {
		doReturn(new CollaboratorPermission(permission, roleName, null)).when(reader).getCollaboratorPermission(PM, "ada");
	}

	@Test
	void triageWriteMaintainAndAdminMayApprove() {
		for (String role : new String[] { "triage", "write", "maintain", "admin" }) {
			githubSays(role, role);
			assertThat(new ApprovalGuard(clients, clock).check(WORKSPACE, ADA, PM).allowed()).as(role).isTrue();
		}
	}

	@Test
	void readOnlyAccessMayNot() {
		githubSays("read", "read");

		assertThat(guard.check(WORKSPACE, ADA, PM)).isEqualTo(new Decision(Denial.INSUFFICIENT_PERMISSION));
	}

	@Test
	void aCustomRoleIsJudgedByTheCoarsePermissionItIsBasedOn() {
		githubSays("read", "reviewer");

		assertThat(guard.check(WORKSPACE, ADA, PM).denial()).isEqualTo(Denial.INSUFFICIENT_PERMISSION);
	}

	@Test
	void someoneGitHubDoesNotKnowAsACollaboratorMayNot() {
		when(reader.getCollaboratorPermission(PM, "ada")).thenThrow(
				new GitHubApiException.NotFound("Not Found", "GET", "/repos/cvut-team/pm/collaborators/ada/permission", "R1"));

		assertThat(guard.check(WORKSPACE, ADA, PM).denial()).isEqualTo(Denial.NOT_A_COLLABORATOR);
	}

	@Test
	void aRepositoryOutsideTheWorkspaceIsRefusedWithoutAskingGitHub() {
		assertThat(guard.check(WORKSPACE, ADA, OTHER).denial()).isEqualTo(Denial.REPOSITORY_NOT_IN_WORKSPACE);

		verify(clients, never()).readerFor(anyLong());
	}

	@Test
	void anAllowedAnswerIsRememberedForFiveMinutesThenAskedAgain() {
		githubSays("write", "write");

		guard.check(WORKSPACE, ADA, PM);
		clock.advance(Duration.ofMinutes(4));
		assertThat(guard.check(WORKSPACE, ADA, PM).allowed()).isTrue();
		verify(reader, times(1)).getCollaboratorPermission(PM, "ada");

		clock.advance(Duration.ofMinutes(1));
		guard.check(WORKSPACE, ADA, PM);
		verify(reader, times(2)).getCollaboratorPermission(PM, "ada");
	}

	@Test
	void aPersonRemovedFromTheTeamLosesTheRightWhenTheRememberedAnswerExpires() {
		githubSays("write", "write");
		assertThat(guard.check(WORKSPACE, ADA, PM).allowed()).isTrue();

		when(reader.getCollaboratorPermission(PM, "ada")).thenThrow(
				new GitHubApiException.NotFound("Not Found", "GET", "/x", "R2"));
		clock.advance(ApprovalGuard.CACHE_TIME);

		assertThat(guard.check(WORKSPACE, ADA, PM).denial()).isEqualTo(Denial.NOT_A_COLLABORATOR);
	}

	@Test
	void aRefusalIsNotRememberedSoGrantedAccessWorksAtOnce() {
		githubSays("read", "read");
		assertThat(guard.check(WORKSPACE, ADA, PM).allowed()).isFalse();

		githubSays("triage", "triage");

		assertThat(guard.check(WORKSPACE, ADA, PM).allowed()).isTrue();
	}

	@Test
	void aGitHubFailureIsNeitherADenialNorRemembered() {
		when(reader.getCollaboratorPermission(PM, "ada")).thenThrow(
				new GitHubApiException.Transient("down", "GET", "/x", 502, "R3", null));
		assertThatThrownBy(() -> guard.check(WORKSPACE, ADA, PM)).isInstanceOf(GitHubApiException.Transient.class);

		githubSays("write", "write");

		assertThat(guard.check(WORKSPACE, ADA, PM).allowed()).isTrue();
	}

	@Test
	void theAnswerIsPerUserAndPerRepository() {
		CurrentUser bob = new CurrentUser(UUID.randomUUID(), 5002, "bob");
		githubSays("write", "write");
		when(reader.getCollaboratorPermission(PM, "bob")).thenReturn(new CollaboratorPermission("read", "read", null));

		assertThat(guard.check(WORKSPACE, ADA, PM).allowed()).isTrue();
		assertThat(guard.check(WORKSPACE, bob, PM).allowed()).as("ada's remembered answer is not bob's").isFalse();
	}
}
