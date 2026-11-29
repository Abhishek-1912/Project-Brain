package com.projectbrain;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;

import java.math.BigDecimal;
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

/** Tenant cases connect as brain_app, so row-level security and grants apply. */
class AgentSchemaTest extends TeamApiTestBase {

	private static final String INSUFFICIENT_PRIVILEGE = "42501";

	private static final String CHECK_VIOLATION = "23514";

	private static final String UNIQUE_VIOLATION = "23505";

	private static final String TOOLS = "ARRAY['list_projects','search_knowledge','get_architecture','list_stories','list_tasks','list_job_roles','list_notes']";

	@Test
	void newTablesForceRowLevelSecurity() throws Exception {
		assertThat(countRows("""
				SELECT count(*) FROM pg_class c JOIN pg_namespace n ON n.oid = c.relnamespace
				WHERE n.nspname = 'brain' AND c.relrowsecurity AND c.relforcerowsecurity
				  AND c.relname IN ('agent_definitions', 'agent_definition_versions', 'task_contracts',
				                    'agent_run_steps', 'agent_submissions', 'organization_budgets')
				""")).isEqualTo(6);
	}

	@Test
	void tenantSeesOnlyItsOwnAgents() throws Exception {
		UUID owner = seedProfile();
		UUID org = seedOrg(owner);
		UUID otherOrg = seedOrg(owner);
		UUID mine = seedAgent(org, seedJobRole(org, "Backend", true), owner).agentId();
		seedAgent(otherOrg, seedJobRole(otherOrg, "Backend", true), owner);

		assertThat(ids(owner, org, "SELECT id FROM brain.agent_definitions")).containsExactly(mine);
	}

	@Test
	void everyNewTableHidesOtherOrganizations() throws Exception {
		UUID owner = seedProfile();
		UUID org = seedOrg(owner);
		UUID otherOrg = seedOrg(owner);
		UUID role = seedJobRole(otherOrg, "Backend", true);
		Agent agent = seedAgent(otherOrg, role, owner);
		UUID project = seedProject(otherOrg, owner, "ACTIVE");
		UUID task = seedTask(otherOrg, project, owner, role);
		seedContract(otherOrg, task, owner);
		UUID run = seedAgentRun(otherOrg, project, task, agent.versionId(), owner, "SUCCEEDED");
		execute("INSERT INTO brain.agent_run_steps (id, organization_id, ai_run_id, step, kind, outcome) "
				+ "VALUES (?, ?, ?, 1, 'MODEL', 'OK')", UUID.randomUUID(), otherOrg, run);
		execute("INSERT INTO brain.agent_submissions (id, organization_id, project_id, task_id, ai_run_id, "
				+ "contract_version, output_kind, content, criteria_report, check_results) "
				+ "VALUES (?, ?, ?, ?, ?, 1, 'DRAFT_CODE', '{}'::jsonb, '[]'::jsonb, '[]'::jsonb)", UUID.randomUUID(),
				otherOrg, project, task, run);
		execute("INSERT INTO brain.organization_budgets (organization_id) VALUES (?)", otherOrg);

		for (String table : List.of("agent_definitions", "agent_definition_versions", "task_contracts",
				"agent_run_steps", "agent_submissions", "organization_budgets")) {
			assertThat(ids(owner, org, "SELECT organization_id FROM brain." + table + " WHERE organization_id = '"
					+ otherOrg + "'")).as(table).isEmpty();
			assertThat(ids(owner, otherOrg, "SELECT organization_id FROM brain." + table + " WHERE organization_id = '"
					+ otherOrg + "'")).as(table).isNotEmpty();
		}
	}

	@Test
	void appCannotChangeAgentVersionsOrContracts() throws Exception {
		UUID owner = seedProfile();
		UUID org = seedOrg(owner);
		UUID role = seedJobRole(org, "Backend", true);
		seedAgent(org, role, owner);
		UUID task = seedTask(org, seedProject(org, owner, "ACTIVE"), owner, role);
		seedContract(org, task, owner);

		try (Connection app = tenant(owner, org)) {
			assertSqlState(app, "UPDATE brain.agent_definition_versions SET playbook = 'changed'", INSUFFICIENT_PRIVILEGE);
			assertSqlState(app, "DELETE FROM brain.agent_definition_versions", INSUFFICIENT_PRIVILEGE);
			assertSqlState(app, "UPDATE brain.task_contracts SET goal = 'changed'", INSUFFICIENT_PRIVILEGE);
			assertSqlState(app, "DELETE FROM brain.task_contracts", INSUFFICIENT_PRIVILEGE);
		}
	}

	@Test
	void agentVersionsRefuseWriteTools() throws Exception {
		UUID owner = seedProfile();
		UUID org = seedOrg(owner);
		UUID role = seedJobRole(org, "Backend", true);
		Agent agent = seedAgent(org, role, owner);

		assertThatThrownBy(() -> execute("""
				INSERT INTO brain.agent_definition_versions (id, organization_id, agent_id, version, role_prompt, playbook,
				    allowed_tools, provider, model, max_tokens_per_run, max_cost_usd_per_run, max_steps, output_kind, created_by)
				VALUES (?, ?, ?, 2, 'Prompt', '', ARRAY['list_tasks','create_task'], 'groq', 'm', 60000, 0.5, 20, 'DRAFT_CODE', ?)
				""", UUID.randomUUID(), org, agent.agentId(), owner))
			.isInstanceOfSatisfying(SQLException.class, ex -> assertThat(ex.getSQLState()).isEqualTo(CHECK_VIOLATION));
	}

	@Test
	void onlyOneActiveAgentRunPerTask() throws Exception {
		UUID owner = seedProfile();
		UUID org = seedOrg(owner);
		UUID role = seedJobRole(org, "Backend", true);
		Agent agent = seedAgent(org, role, owner);
		UUID project = seedProject(org, owner, "ACTIVE");
		UUID task = seedTask(org, project, owner, role);
		seedContract(org, task, owner);
		seedAgentRun(org, project, task, agent.versionId(), owner, "RUNNING");

		assertThatThrownBy(() -> seedAgentRun(org, project, task, agent.versionId(), owner, "QUEUED"))
			.isInstanceOfSatisfying(SQLException.class, ex -> assertThat(ex.getSQLState()).isEqualTo(UNIQUE_VIOLATION));
		execute("UPDATE brain.ai_runs SET status = 'SUCCEEDED' WHERE task_id = ?", task);
		seedAgentRun(org, project, task, agent.versionId(), owner, "QUEUED");
	}

	@Test
	void agentRunNeedsTaskAndAgentVersion() throws Exception {
		UUID owner = seedProfile();
		UUID org = seedOrg(owner);
		UUID project = seedProject(org, owner, "ACTIVE");

		assertThatThrownBy(() -> execute("""
				INSERT INTO brain.ai_runs (id, organization_id, project_id, run_type, requested_by)
				VALUES (?, ?, ?, 'AGENT', ?)
				""", UUID.randomUUID(), org, project, owner))
			.isInstanceOfSatisfying(SQLException.class, ex -> assertThat(ex.getSQLState()).isEqualTo(CHECK_VIOLATION))
			.hasMessageContaining("ai_runs_agent_fields");
	}

	@Test
	void analysisRunStillNeedsADocument() throws Exception {
		UUID owner = seedProfile();
		UUID org = seedOrg(owner);
		UUID project = seedProject(org, owner, "ACTIVE");

		assertThatThrownBy(() -> execute("""
				INSERT INTO brain.ai_runs (id, organization_id, project_id, run_type, requested_by)
				VALUES (?, ?, ?, 'ANALYSIS', ?)
				""", UUID.randomUUID(), org, project, owner))
			.isInstanceOfSatisfying(SQLException.class, ex -> assertThat(ex.getSQLState()).isEqualTo(CHECK_VIOLATION));
		execute("""
				INSERT INTO brain.ai_runs (id, organization_id, project_id, run_type, requested_by)
				VALUES (?, ?, ?, 'CONTRACT_DRAFT', ?)
				""", UUID.randomUUID(), org, project, owner);
	}

	@Test
	void agentRunTokenNeedsItsRun() throws Exception {
		UUID owner = seedProfile();
		UUID org = seedOrg(owner);

		assertThatThrownBy(() -> seedToken(owner, org, uniqueHash(), "AGENT_RUN", null))
			.isInstanceOfSatisfying(SQLException.class, ex -> assertThat(ex.getSQLState()).isEqualTo(CHECK_VIOLATION));
	}

	@Test
	void resolveReturnsKindToolsAndRun() throws Exception {
		UUID owner = seedProfile();
		UUID org = seedOrg(owner);
		UUID role = seedJobRole(org, "Backend", true);
		Agent agent = seedAgent(org, role, owner);
		UUID project = seedProject(org, owner, "ACTIVE");
		UUID task = seedTask(org, project, owner, role);
		seedContract(org, task, owner);
		UUID run = seedAgentRun(org, project, task, agent.versionId(), owner, "RUNNING");
		String personalHash = uniqueHash();
		String runHash = uniqueHash();
		UUID personal = seedToken(owner, org, personalHash, "PERSONAL", null);
		UUID runToken = seedToken(owner, org, runHash, "AGENT_RUN", run);

		assertThat(resolve(personalHash)).containsExactly(personal + " PERSONAL null null");
		assertThat(resolve(runHash)).containsExactly(runToken + " AGENT_RUN " + run + " {list_tasks,list_notes}");
	}

	@Test
	void runTokenStopsResolvingWhenItsRunEnds() throws Exception {
		UUID owner = seedProfile();
		UUID org = seedOrg(owner);
		UUID role = seedJobRole(org, "Backend", true);
		Agent agent = seedAgent(org, role, owner);
		UUID project = seedProject(org, owner, "ACTIVE");
		UUID task = seedTask(org, project, owner, role);
		seedContract(org, task, owner);
		UUID run = seedAgentRun(org, project, task, agent.versionId(), owner, "QUEUED");
		String hash = uniqueHash();
		seedToken(owner, org, hash, "AGENT_RUN", run);

		assertThat(resolve(hash)).hasSize(1);
		execute("UPDATE brain.ai_runs SET status = 'LIMIT_REACHED' WHERE id = ?", run);
		assertThat(resolve(hash)).isEmpty();
	}

	@Test
	void abandonedAgentRunsAreLeftForAgentRecovery() throws Exception {
		UUID owner = seedProfile();
		UUID org = seedOrg(owner);
		UUID role = seedJobRole(org, "Backend", true);
		Agent agent = seedAgent(org, role, owner);
		UUID project = seedProject(org, owner, "ACTIVE");
		UUID task = seedTask(org, project, owner, role);
		seedContract(org, task, owner);
		UUID run = seedAgentRun(org, project, task, agent.versionId(), owner, "RUNNING");

		try (Connection app = appConnection()) {
			app.prepareStatement("SELECT brain.fail_abandoned_ai_runs()").execute();
		}
		assertThat(countRows("SELECT count(*) FROM brain.ai_runs WHERE id = ? AND status = 'RUNNING'", run)).isEqualTo(1);

		List<String> recovered = new ArrayList<>();
		try (Connection app = appConnection();
				PreparedStatement statement = app.prepareStatement(
						"SELECT run_id, org_id, task_id, requested_by, previous_task_status FROM brain.fail_abandoned_agent_runs()");
				ResultSet rows = statement.executeQuery()) {
			while (rows.next()) {
				recovered.add(rows.getString(1) + " " + rows.getString(2) + " " + rows.getString(3) + " "
						+ rows.getString(4) + " " + rows.getString(5));
			}
		}
		assertThat(recovered).contains(run + " " + org + " " + task + " " + owner + " TODO");
		assertThat(countRows("SELECT count(*) FROM brain.ai_runs WHERE id = ? AND status = 'FAILED' AND error_code = 'ABANDONED'",
				run)).isEqualTo(1);
	}

	@Test
	void taskReviewsCanLinkAnAgentRun() throws Exception {
		assertThat(countRows("""
				SELECT count(*) FROM information_schema.columns
				WHERE table_schema = 'brain' AND table_name = 'task_reviews' AND column_name = 'agent_run_id'
				""")).isEqualTo(1);
	}

	@Test
	void existingOrganizationsReceiveStandardAgentsAndABudget() throws Exception {
		String url = createBootstrappedDatabase("agents_" + UUID.randomUUID().toString().replace("-", ""));
		migrate(url, "7");
		UUID user = UUID.randomUUID();
		UUID org = UUID.randomUUID();
		try (Connection admin = adminConnection(url)) {
			update(admin, "INSERT INTO brain.profiles (id, email, display_name) VALUES (?, 'old@example.test', 'Old')", user);
			update(admin, "INSERT INTO brain.organizations (id, name, slug, created_by) VALUES (?, 'Old Org', 'old-org', ?)",
					org, user);
			for (String name : List.of("Project Manager", "Architect", "Frontend", "QA", "DevOps")) {
				update(admin, "INSERT INTO brain.job_roles (id, organization_id, name) VALUES (gen_random_uuid(), ?, '" + name + "')",
						org);
			}
			update(admin, "INSERT INTO brain.job_roles (id, organization_id, name, active) VALUES (gen_random_uuid(), ?, 'Backend', false)",
					org);
		}

		migrate(url, "latest");

		Map<String, String> outputs = new HashMap<>();
		try (Connection admin = adminConnection(url);
				PreparedStatement statement = admin.prepareStatement("""
						SELECT d.key, v.output_kind FROM brain.agent_definitions d
						JOIN brain.agent_definition_versions v ON v.id = d.current_version_id
						WHERE d.organization_id = ? AND d.is_standard AND d.active AND v.version = 1
						""")) {
			statement.setObject(1, org);
			try (ResultSet rows = statement.executeQuery()) {
				while (rows.next()) {
					outputs.put(rows.getString(1), rows.getString(2));
				}
			}
		}
		assertThat(outputs).containsExactlyInAnyOrderEntriesOf(Map.of("PROJECT_MANAGER", "TASK_BREAKDOWN", "ARCHITECT",
				"DESIGN_NOTES", "FRONTEND", "DRAFT_CODE", "QA", "TEST_CASES", "DEVOPS", "RELEASE_STEPS"));

		try (Connection admin = adminConnection(url);
				PreparedStatement statement = admin.prepareStatement(
						"SELECT monthly_limit_usd, monthly_token_limit, warn_percent FROM brain.organization_budgets WHERE organization_id = ?")) {
			statement.setObject(1, org);
			try (ResultSet rows = statement.executeQuery()) {
				assertThat(rows.next()).isTrue();
				assertThat(rows.getBigDecimal(1)).isEqualByComparingTo(new BigDecimal("5.00"));
				assertThat(rows.getLong(2)).isEqualTo(2_000_000L);
				assertThat(rows.getInt(3)).isEqualTo(80);
			}
		}
	}

	private static String uniqueHash() {
		return (UUID.randomUUID().toString() + UUID.randomUUID()).replace("-", "");
	}

	private record Agent(UUID agentId, UUID versionId) {
	}

	private static Agent seedAgent(UUID org, UUID role, UUID user) throws SQLException {
		UUID agent = UUID.randomUUID();
		UUID version = UUID.randomUUID();
		execute("""
				INSERT INTO brain.agent_definitions (id, organization_id, key, name, approver_job_role_id, is_standard, created_by)
				VALUES (?, ?, 'BACKEND', 'Backend agent', ?, true, ?)
				""", agent, org, role, user);
		execute("INSERT INTO brain.agent_definition_versions (id, organization_id, agent_id, version, role_prompt, playbook, "
				+ "allowed_tools, provider, model, max_tokens_per_run, max_cost_usd_per_run, max_steps, output_kind, created_by) "
				+ "VALUES (?, ?, ?, 1, 'Prompt', '', " + TOOLS + ", 'groq', 'm', 60000, 0.5, 20, 'DRAFT_CODE', ?)", version, org,
				agent, user);
		execute("UPDATE brain.agent_definitions SET current_version_id = ? WHERE id = ?", version, agent);
		return new Agent(agent, version);
	}

	private static UUID seedTask(UUID org, UUID project, UUID user, UUID role) throws SQLException {
		UUID task = UUID.randomUUID();
		execute("""
				INSERT INTO brain.tasks (id, organization_id, project_id, title, status, created_by, responsible_job_role_id)
				VALUES (?, ?, ?, 'Task', 'TODO', ?, ?)
				""", task, org, project, user, role);
		return task;
	}

	private static void seedContract(UUID org, UUID task, UUID user) throws SQLException {
		execute("""
				INSERT INTO brain.task_contracts (id, organization_id, project_id, task_id, version, goal, acceptance_criteria,
				    inputs, output_kind, checks, created_by)
				SELECT ?, organization_id, project_id, id, 1, 'Goal', '["Works"]'::jsonb, '{}'::jsonb, 'DRAFT_CODE',
				    ARRAY['CRITERIA_ANSWERED'], ?
				FROM brain.tasks WHERE id = ? AND organization_id = ?
				""", UUID.randomUUID(), user, task, org);
	}

	private static UUID seedAgentRun(UUID org, UUID project, UUID task, UUID version, UUID user, String status)
			throws SQLException {
		UUID run = UUID.randomUUID();
		execute("""
				INSERT INTO brain.ai_runs (id, organization_id, project_id, run_type, status, task_id, agent_version_id,
				    contract_version, previous_task_status, requested_by)
				VALUES (?, ?, ?, 'AGENT', ?, ?, ?, 1, 'TODO', ?)
				""", run, org, project, status, task, version, user);
		return run;
	}

	private static UUID seedToken(UUID user, UUID org, String hash, String kind, UUID run) throws SQLException {
		UUID id = UUID.randomUUID();
		execute("""
				INSERT INTO brain.access_tokens (id, user_id, organization_id, name, token_hash, display_prefix, scope,
				    expires_at, kind, ai_run_id, allowed_tools)
				VALUES (?, ?, ?, 'Token', ?, 'pb_abcde', 'READ', now() + interval '1 day', ?, ?, ?)
				""", id, user, org, hash, kind, run, run == null ? null : new String[] { "list_tasks", "list_notes" });
		return id;
	}

	private static List<String> resolve(String hash) throws SQLException {
		List<String> rows = new ArrayList<>();
		try (Connection app = appConnection();
				PreparedStatement statement = app.prepareStatement(
						"SELECT token_id, kind, ai_run_id, allowed_tools FROM brain.resolve_access_token(?)")) {
			statement.setString(1, hash);
			try (ResultSet result = statement.executeQuery()) {
				while (result.next()) {
					rows.add(result.getString(1) + " " + result.getString(2) + " " + result.getString(3) + " "
							+ result.getString(4));
				}
			}
		}
		return rows;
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

	private static void assertSqlState(Connection app, String sql, String state) {
		assertThatThrownBy(() -> app.prepareStatement(sql).executeUpdate())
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
