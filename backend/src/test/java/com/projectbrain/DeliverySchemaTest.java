package com.projectbrain;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;

import java.sql.Connection;
import java.sql.PreparedStatement;
import java.sql.ResultSet;
import java.sql.SQLException;
import java.util.ArrayList;
import java.util.HashMap;
import java.util.List;
import java.util.Map;
import java.util.UUID;

import com.projectbrain.support.TeamApiTestBase;
import org.junit.jupiter.api.Test;

/** Phase 7 schema. Tenant cases connect as brain_app, so row-level security and grants apply. */
class DeliverySchemaTest extends TeamApiTestBase {

	private static final String INSUFFICIENT_PRIVILEGE = "42501";

	private static final String CHECK_VIOLATION = "23514";

	private static final String UNIQUE_VIOLATION = "23505";

	private static final String TOOLS = "ARRAY['list_tasks']";

	private static final List<String> NEW_TABLES = List.of("project_repositories", "task_pull_requests",
			"worker_tickets", "jira_connections", "project_jira_links", "task_jira_sync");

	@Test
	void newTablesForceRowLevelSecurity() throws Exception {
		assertThat(countRows("""
				SELECT count(*) FROM pg_class c JOIN pg_namespace n ON n.oid = c.relnamespace
				WHERE n.nspname = 'brain' AND c.relrowsecurity AND c.relforcerowsecurity
				  AND c.relname IN ('project_repositories', 'task_pull_requests', 'worker_tickets',
				                    'jira_connections', 'project_jira_links', 'task_jira_sync')
				""")).isEqualTo(NEW_TABLES.size());
	}

	@Test
	void everyNewTableHidesOtherOrganizations() throws Exception {
		UUID owner = seedProfile();
		UUID org = seedOrg(owner);
		Fixture other = fixture(owner);
		UUID repo = seedRepository(other.org, other.project, owner);
		seedPullRequest(other.org, other.project, other.task, repo, "pb/a", "OPEN");
		execute("INSERT INTO brain.worker_tickets (id, organization_id, ai_run_id, ticket_hash, expires_at) "
				+ "VALUES (?, ?, ?, '\\x01'::bytea, now() + interval '2 minutes')", UUID.randomUUID(), other.org, other.run);
		seedJiraConnection(other.org, owner);
		execute("INSERT INTO brain.project_jira_links (organization_id, project_id, jira_project_key, linked_by) "
				+ "VALUES (?, ?, 'ABC', ?)", other.org, other.project, owner);
		execute("INSERT INTO brain.task_jira_sync (organization_id, task_id) VALUES (?, ?)", other.org, other.task);

		for (String table : NEW_TABLES) {
			String sql = "SELECT organization_id FROM brain." + table + " WHERE organization_id = '" + other.org + "'";
			assertThat(ids(owner, org, sql)).as(table).isEmpty();
			assertThat(ids(owner, other.org, sql)).as(table).isNotEmpty();
		}
	}

	@Test
	void aTaskHasAtMostOneOpenPullRequest() throws Exception {
		UUID owner = seedProfile();
		Fixture f = fixture(owner);
		UUID repo = seedRepository(f.org, f.project, owner);
		seedPullRequest(f.org, f.project, f.task, repo, "pb/one", "CLOSED");
		seedPullRequest(f.org, f.project, f.task, repo, "pb/one-2", "OPEN");

		assertThatThrownBy(() -> seedPullRequest(f.org, f.project, f.task, repo, "pb/one-3", "OPEN"))
			.isInstanceOfSatisfying(SQLException.class, ex -> assertThat(ex.getSQLState()).isEqualTo(UNIQUE_VIOLATION));
	}

	@Test
	void aTaskCanWaitForMergeAsApproved() throws Exception {
		UUID owner = seedProfile();
		Fixture f = fixture(owner);
		execute("UPDATE brain.tasks SET status = 'APPROVED' WHERE id = ?", f.task);
		assertThat(countRows("SELECT count(*) FROM brain.tasks WHERE id = ? AND status = 'APPROVED'", f.task)).isEqualTo(1);
	}

	@Test
	void agentVersionsKeepASetOfOutputKinds() throws Exception {
		UUID owner = seedProfile();
		Fixture f = fixture(owner);
		assertThat(countRows("SELECT count(*) FROM brain.agent_definition_versions WHERE id = ? "
				+ "AND output_kinds = ARRAY['DRAFT_CODE']", f.versionId)).isEqualTo(1);

		assertThatThrownBy(() -> execute("INSERT INTO brain.agent_definition_versions (id, organization_id, agent_id, "
				+ "version, role_prompt, allowed_tools, provider, model, output_kind, output_kinds, created_by) "
				+ "VALUES (?, ?, ?, 2, 'P', " + TOOLS + ", 'groq', 'm', 'DRAFT_CODE', ARRAY[]::text[], ?)",
				UUID.randomUUID(), f.org, f.agentId, owner))
			.isInstanceOfSatisfying(SQLException.class, ex -> assertThat(ex.getSQLState()).isEqualTo(CHECK_VIOLATION));
		assertThatThrownBy(() -> execute("INSERT INTO brain.agent_definition_versions (id, organization_id, agent_id, "
				+ "version, role_prompt, allowed_tools, provider, model, output_kind, output_kinds, created_by) "
				+ "VALUES (?, ?, ?, 2, 'P', " + TOOLS + ", 'groq', 'm', 'PLAN', ARRAY['CODE_CHANGE'], ?)",
				UUID.randomUUID(), f.org, f.agentId, owner))
			.isInstanceOfSatisfying(SQLException.class, ex -> assertThat(ex.getSQLState()).isEqualTo(CHECK_VIOLATION));
		execute("INSERT INTO brain.agent_definition_versions (id, organization_id, agent_id, version, role_prompt, "
				+ "allowed_tools, provider, model, output_kind, output_kinds, created_by) "
				+ "VALUES (?, ?, ?, 2, 'P', " + TOOLS + ", 'groq', 'm', 'CODE_CHANGE', ARRAY['DRAFT_CODE','CODE_CHANGE'], ?)",
				UUID.randomUUID(), f.org, f.agentId, owner);
	}

	@Test
	void codingStepsCarryASummaryAndLink() throws Exception {
		UUID owner = seedProfile();
		Fixture f = fixture(owner);
		execute("INSERT INTO brain.agent_run_steps (id, organization_id, ai_run_id, step, kind, summary, link, outcome) "
				+ "VALUES (?, ?, ?, 1, 'FILE_WRITE', 'wrote src/a.ts', 'https://github.com/o/r/commit/abc', 'OK')",
				UUID.randomUUID(), f.org, f.run);
		assertThat(countRows("SELECT count(*) FROM brain.agent_run_steps WHERE ai_run_id = ? AND kind = 'FILE_WRITE'",
				f.run)).isEqualTo(1);
	}

	@Test
	void reviewsCanMarkAnApprovalStale() throws Exception {
		UUID owner = seedProfile();
		Fixture f = fixture(owner);
		execute("INSERT INTO brain.task_reviews (id, organization_id, project_id, task_id, task_version, actor_id, "
				+ "job_role_id, action, approved_sha) VALUES (?, ?, ?, ?, 0, ?, "
				+ "(SELECT responsible_job_role_id FROM brain.tasks WHERE id = ?), 'STALE', 'abc123')",
				UUID.randomUUID(), f.org, f.project, f.task, owner, f.task);
		assertThat(countRows("SELECT count(*) FROM brain.task_reviews WHERE task_id = ? AND action = 'STALE'", f.task))
			.isEqualTo(1);
	}

	@Test
	void jiraIssueKeysAreUniquePerProject() throws Exception {
		UUID owner = seedProfile();
		Fixture f = fixture(owner);
		execute("UPDATE brain.tasks SET jira_issue_key = 'ABC-1' WHERE id = ?", f.task);
		assertThatThrownBy(() -> execute("""
				INSERT INTO brain.tasks (id, organization_id, project_id, title, status, created_by, jira_issue_key)
				VALUES (?, ?, ?, 'Copy', 'BACKLOG', ?, 'ABC-1')
				""", UUID.randomUUID(), f.org, f.project, owner))
			.isInstanceOfSatisfying(SQLException.class, ex -> assertThat(ex.getSQLState()).isEqualTo(UNIQUE_VIOLATION));
	}

	@Test
	void theJiraTokenIsReadableOnlyThroughItsFunction() throws Exception {
		UUID owner = seedProfile();
		UUID org = seedOrg(owner);
		UUID otherOrg = seedOrg(owner);
		seedJiraConnection(org, owner);
		seedJiraConnection(otherOrg, owner);

		try (Connection app = tenant(owner, org)) {
			assertSqlState(app, "SELECT token_ciphertext FROM brain.jira_connections", INSUFFICIENT_PRIVILEGE);
		}
		try (Connection app = tenant(owner, org)) {
			assertThat(rowCount(app, "SELECT site_url FROM brain.jira_connections")).isEqualTo(1);
			assertThat(rowCount(app, "SELECT ciphertext FROM brain.jira_token('" + org + "') WHERE ciphertext IS NOT NULL"))
				.isEqualTo(1);
			assertThat(rowCount(app, "SELECT ciphertext FROM brain.jira_token('" + otherOrg + "')")).isZero();
		}
	}

	@Test
	void abandonedAgentRunsReturnTheirWorkerHandle() throws Exception {
		UUID owner = seedProfile();
		Fixture f = fixture(owner);
		execute("UPDATE brain.ai_runs SET status = 'RUNNING', worker_handle = 'container-1' WHERE id = ?", f.run);

		List<String> handles = new ArrayList<>();
		try (Connection app = appConnection();
				PreparedStatement statement = app.prepareStatement(
						"SELECT run_id, worker_handle FROM brain.fail_abandoned_agent_runs()");
				ResultSet rows = statement.executeQuery()) {
			while (rows.next()) {
				handles.add(rows.getString(1) + " " + rows.getString(2));
			}
		}
		assertThat(handles).contains(f.run + " container-1");
	}

	@Test
	void existingCodingAgentsGainCodeChange() throws Exception {
		String url = createBootstrappedDatabase("delivery_" + UUID.randomUUID().toString().replace("-", ""));
		migrate(url, "8");
		UUID user = UUID.randomUUID();
		UUID org = UUID.randomUUID();
		try (Connection admin = adminConnection(url)) {
			update(admin, "INSERT INTO brain.profiles (id, email, display_name) VALUES (?, 'old@example.test', 'Old')", user);
			update(admin, "INSERT INTO brain.organizations (id, name, slug, created_by) VALUES (?, 'Old Org', 'old-org', ?)",
					org, user);
			for (String[] agent : List.of(new String[] { "BACKEND", "Backend", "DRAFT_CODE" },
					new String[] { "PROJECT_MANAGER", "Project Manager", "TASK_BREAKDOWN" })) {
				UUID role = UUID.randomUUID();
				UUID id = UUID.randomUUID();
				UUID version = UUID.randomUUID();
				update(admin, "INSERT INTO brain.job_roles (id, organization_id, name) VALUES (?, ?, ?)", role, org,
						agent[1]);
				update(admin, "INSERT INTO brain.agent_definitions (id, organization_id, key, name, approver_job_role_id, "
						+ "is_standard, created_by) VALUES (?, ?, ?, ?, ?, true, ?)", id, org, agent[0], agent[1] + " agent",
						role, user);
				update(admin, "INSERT INTO brain.agent_definition_versions (id, organization_id, agent_id, version, "
						+ "role_prompt, allowed_tools, provider, model, output_kind, created_by) "
						+ "VALUES (?, ?, ?, 2, 'Real prompt from the repository', " + TOOLS + ", 'groq', 'm', ?, ?)",
						version, org, id, agent[2], user);
				update(admin, "UPDATE brain.agent_definitions SET current_version_id = ? WHERE id = ?", version, id);
			}
		}

		migrate(url, "latest");

		Map<String, String> current = new HashMap<>();
		try (Connection admin = adminConnection(url);
				PreparedStatement statement = admin.prepareStatement("""
						SELECT d.key, v.version || ' ' || v.output_kind || ' ' || array_to_string(v.output_kinds, ',')
						    || ' ' || v.role_prompt
						FROM brain.agent_definitions d
						JOIN brain.agent_definition_versions v ON v.id = d.current_version_id
						WHERE d.organization_id = ?
						""")) {
			statement.setObject(1, org);
			try (ResultSet rows = statement.executeQuery()) {
				while (rows.next()) {
					current.put(rows.getString(1), rows.getString(2));
				}
			}
		}
		assertThat(current).containsExactlyInAnyOrderEntriesOf(Map.of(
				"BACKEND", "3 DRAFT_CODE DRAFT_CODE,CODE_CHANGE Real prompt from the repository",
				"PROJECT_MANAGER", "2 TASK_BREAKDOWN TASK_BREAKDOWN Real prompt from the repository"));
	}

	private record Fixture(UUID org, UUID project, UUID task, UUID agentId, UUID versionId, UUID run) {
	}

	private static Fixture fixture(UUID owner) throws SQLException {
		UUID org = seedOrg(owner);
		UUID role = seedJobRole(org, "Backend", true);
		UUID project = seedProject(org, owner, "ACTIVE");
		UUID task = UUID.randomUUID();
		execute("""
				INSERT INTO brain.tasks (id, organization_id, project_id, title, status, created_by, responsible_job_role_id)
				VALUES (?, ?, ?, 'Task', 'TODO', ?, ?)
				""", task, org, project, owner, role);
		UUID agent = UUID.randomUUID();
		UUID version = UUID.randomUUID();
		execute("""
				INSERT INTO brain.agent_definitions (id, organization_id, key, name, approver_job_role_id, is_standard, created_by)
				VALUES (?, ?, 'BACKEND', 'Backend agent', ?, true, ?)
				""", agent, org, role, owner);
		execute("INSERT INTO brain.agent_definition_versions (id, organization_id, agent_id, version, role_prompt, "
				+ "allowed_tools, provider, model, output_kind, created_by) "
				+ "VALUES (?, ?, ?, 1, 'Prompt', " + TOOLS + ", 'groq', 'm', 'DRAFT_CODE', ?)", version, org, agent, owner);
		execute("UPDATE brain.agent_definitions SET current_version_id = ? WHERE id = ?", version, agent);
		UUID run = UUID.randomUUID();
		execute("""
				INSERT INTO brain.ai_runs (id, organization_id, project_id, run_type, status, task_id, agent_version_id,
				    contract_version, previous_task_status, requested_by)
				VALUES (?, ?, ?, 'AGENT', 'QUEUED', ?, ?, 1, 'TODO', ?)
				""", run, org, project, task, version, owner);
		return new Fixture(org, project, task, agent, version, run);
	}

	private static UUID seedRepository(UUID org, UUID project, UUID user) throws SQLException {
		UUID id = UUID.randomUUID();
		execute("""
				INSERT INTO brain.project_repositories (id, organization_id, project_id, github_owner, github_repo,
				    github_repo_id, installation_id, default_branch, linked_by)
				VALUES (?, ?, ?, 'acme', 'shop', 42, 7, 'main', ?)
				""", id, org, project, user);
		return id;
	}

	private static void seedPullRequest(UUID org, UUID project, UUID task, UUID repo, String branch, String state)
			throws SQLException {
		execute("""
				INSERT INTO brain.task_pull_requests (id, organization_id, project_id, task_id, repository_id, branch,
				    number, url, state, head_sha)
				VALUES (?, ?, ?, ?, ?, ?, 1, 'https://github.com/acme/shop/pull/1', ?, 'abc')
				""", UUID.randomUUID(), org, project, task, repo, branch, state);
	}

	private static void seedJiraConnection(UUID org, UUID user) throws SQLException {
		execute("""
				INSERT INTO brain.jira_connections (organization_id, site_url, account_email, token_ciphertext,
				    token_nonce, connected_by)
				VALUES (?, 'https://acme.atlassian.net', 'bot@example.test', '\\x0102'::bytea, '\\x03'::bytea, ?)
				""", org, user);
	}

	private static List<UUID> ids(UUID user, UUID org, String sql) throws SQLException {
		List<UUID> found = new ArrayList<>();
		try (Connection app = tenant(user, org);
				PreparedStatement statement = app.prepareStatement(sql);
				ResultSet rows = statement.executeQuery()) {
			while (rows.next()) {
				found.add(rows.getObject(1, UUID.class));
			}
		}
		return found;
	}

	private static int rowCount(Connection app, String sql) throws SQLException {
		int count = 0;
		try (PreparedStatement statement = app.prepareStatement(sql); ResultSet rows = statement.executeQuery()) {
			while (rows.next()) {
				count++;
			}
		}
		return count;
	}

	private static void assertSqlState(Connection app, String sql, String state) {
		assertThatThrownBy(() -> app.prepareStatement(sql).executeQuery())
			.isInstanceOfSatisfying(SQLException.class, ex -> assertThat(ex.getSQLState()).isEqualTo(state));
	}

	private static void update(Connection connection, String sql, Object... params) throws SQLException {
		try (PreparedStatement statement = connection.prepareStatement(sql)) {
			for (int i = 0; i < params.length; i++) {
				statement.setObject(i + 1, params[i]);
			}
			statement.executeUpdate();
		}
	}

	private static Connection tenant(UUID user, UUID org) throws SQLException {
		Connection app = appConnection();
		try (PreparedStatement statement = app.prepareStatement(
				"SELECT set_config('app.current_user_id', ?, false), set_config('app.current_org_id', ?, false)")) {
			statement.setString(1, user.toString());
			statement.setString(2, org.toString());
			statement.execute();
		}
		return app;
	}

}
