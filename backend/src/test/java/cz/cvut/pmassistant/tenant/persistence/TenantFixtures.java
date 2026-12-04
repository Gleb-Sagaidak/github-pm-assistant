package cz.cvut.pmassistant.tenant.persistence;

import java.time.Instant;
import java.time.ZoneOffset;
import java.util.UUID;
import java.util.concurrent.atomic.AtomicLong;

import org.springframework.jdbc.core.JdbcTemplate;

/**
 * Rows of the tenant tables for tests that need a real workspace (runs now reference one). Plain SQL, so it
 * works without a transaction and does not depend on the entities under test.
 */
public final class TenantFixtures {

	private static final AtomicLong GITHUB_IDS = new AtomicLong(1000);
	private static final Instant SEEN = Instant.parse("2026-11-01T00:00:00Z");

	private TenantFixtures() {
	}

	public static UUID user(JdbcTemplate jdbc, String login) {
		UUID id = UUID.randomUUID();
		jdbc.update("insert into app_user (id, github_user_id, login, created_at, last_login_at) values (?, ?, ?, ?, ?)",
				id, GITHUB_IDS.incrementAndGet(), login, SEEN.atOffset(ZoneOffset.UTC),
				SEEN.atOffset(ZoneOffset.UTC));
		return id;
	}

	public static UUID installation(JdbcTemplate jdbc, String account) {
		UUID id = UUID.randomUUID();
		jdbc.update("""
				insert into github_installation (id, github_installation_id, account_github_id, account_login,
				    account_type, created_at, updated_at) values (?, ?, ?, ?, 'ORGANIZATION', ?, ?)""",
				id, GITHUB_IDS.incrementAndGet(), GITHUB_IDS.incrementAndGet(), account,
				SEEN.atOffset(ZoneOffset.UTC), SEEN.atOffset(ZoneOffset.UTC));
		return id;
	}

	/** A workspace with the given id, owned by a new user, on a new installation. */
	public static UUID workspace(JdbcTemplate jdbc, UUID workspaceId) {
		UUID owner = user(jdbc, "lead-" + workspaceId);
		UUID installation = installation(jdbc, "org-" + workspaceId);
		jdbc.update("insert into workspace (id, name, installation_id, owner_id, created_at) values (?, ?, ?, ?, ?)",
				workspaceId, "Workspace " + workspaceId, installation, owner, SEEN.atOffset(ZoneOffset.UTC));
		return owner;
	}

	/** Empties the suggestion tables, children first. Suggestions reference runs: call before emptying {@code agent_run}. */
	public static void cleanSuggestions(JdbcTemplate jdbc) {
		jdbc.execute("delete from action_result");
		jdbc.execute("delete from suggested_action");
		jdbc.execute("delete from decision");
		jdbc.execute("delete from suggestion");
	}

	/** Empties the tenant tables, children first. Call after {@code agent_run} has been emptied. */
	public static void clean(JdbcTemplate jdbc) {
		jdbc.execute("delete from repository_label");
		// Not a delete: the audit log refuses to lose rows, and TRUNCATE is the one operation its trigger leaves open.
		jdbc.execute("truncate audit_event");
		jdbc.execute("delete from workspace_repository");
		jdbc.execute("delete from workspace");
		jdbc.execute("delete from github_installation");
		jdbc.execute("delete from app_user");
	}
}
