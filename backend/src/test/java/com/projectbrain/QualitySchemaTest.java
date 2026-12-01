package com.projectbrain;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;

import java.sql.Connection;
import java.sql.PreparedStatement;
import java.sql.ResultSet;
import java.sql.SQLException;
import java.util.ArrayList;
import java.util.List;
import java.util.UUID;

import com.projectbrain.support.TeamApiTestBase;
import org.junit.jupiter.api.Test;

/** Phase 8 schema. Tenant cases connect as brain_app, so row-level security and grants apply. */
class QualitySchemaTest extends TeamApiTestBase {

	private static final String CHECK_VIOLATION = "23514";

	private static final String UNIQUE_VIOLATION = "23505";

	private static final List<String> NEW_TABLES = List.of("test_rounds", "test_cases", "releases", "release_items");

	@Test
	void newTablesForceRowLevelSecurity() throws Exception {
		assertThat(countRows("""
				SELECT count(*) FROM pg_class c JOIN pg_namespace n ON n.oid = c.relnamespace
				WHERE n.nspname = 'brain' AND c.relrowsecurity AND c.relforcerowsecurity
				  AND c.relname IN ('test_rounds', 'test_cases', 'releases', 'release_items')
				""")).isEqualTo(NEW_TABLES.size());
	}

	@Test
	void everyNewTableHidesOtherOrganizations() throws Exception {
		UUID owner = seedProfile();
		UUID org = seedOrg(owner);
		Fixture other = fixture(owner);
		UUID round = seedRound(other, 1, "OPEN");
		execute("INSERT INTO brain.test_cases (id, organization_id, round_id, position, title, result, source) "
				+ "VALUES (?, ?, ?, 0, 'Login works', 'PENDING', 'PERSON')", UUID.randomUUID(), other.org, round);
		UUID release = seedRelease(other, "v1");
		execute("UPDATE brain.tasks SET status = 'DONE' WHERE id = ?", other.task);
		execute("INSERT INTO brain.release_items (organization_id, release_id, task_id) VALUES (?, ?, ?)", other.org,
				release, other.task);

		for (String table : NEW_TABLES) {
			String sql = "SELECT organization_id FROM brain." + table + " WHERE organization_id = '" + other.org + "'";
			assertThat(ids(owner, org, sql)).as(table).isEmpty();
			assertThat(ids(owner, other.org, sql)).as(table).isNotEmpty();
		}
	}

	@Test
	void aTaskHasAtMostOneOpenRound() throws Exception {
		Fixture f = fixture(seedProfile());
		seedRound(f, 1, "FAILED");
		seedRound(f, 2, "OPEN");
		assertThatThrownBy(() -> seedRound(f, 3, "OPEN"))
			.isInstanceOfSatisfying(SQLException.class, ex -> assertThat(ex.getSQLState()).isEqualTo(UNIQUE_VIOLATION));
	}

	@Test
	void aTaskCanBeInTesting() throws Exception {
		Fixture f = fixture(seedProfile());
		execute("UPDATE brain.tasks SET status = 'IN_TESTING' WHERE id = ?", f.task);
		assertThat(countRows("SELECT count(*) FROM brain.tasks WHERE id = ? AND status = 'IN_TESTING'", f.task))
			.isEqualTo(1);
		execute("UPDATE brain.ai_runs SET previous_task_status = 'IN_TESTING', run_mode = 'QA' WHERE id = ?", f.run);
	}

	@Test
	void defectsNeedASeverityAndPlainTasksHaveNone() throws Exception {
		UUID owner = seedProfile();
		Fixture f = fixture(owner);
		assertThatThrownBy(() -> execute("""
				INSERT INTO brain.tasks (id, organization_id, project_id, title, status, created_by, task_type)
				VALUES (?, ?, ?, 'Bug', 'BACKLOG', ?, 'DEFECT')
				""", UUID.randomUUID(), f.org, f.project, owner))
			.isInstanceOfSatisfying(SQLException.class, ex -> assertThat(ex.getSQLState()).isEqualTo(CHECK_VIOLATION));
		assertThatThrownBy(() -> execute("""
				INSERT INTO brain.tasks (id, organization_id, project_id, title, status, created_by, severity)
				VALUES (?, ?, ?, 'Plain', 'BACKLOG', ?, 'HIGH')
				""", UUID.randomUUID(), f.org, f.project, owner))
			.isInstanceOfSatisfying(SQLException.class, ex -> assertThat(ex.getSQLState()).isEqualTo(CHECK_VIOLATION));
		execute("""
				INSERT INTO brain.tasks (id, organization_id, project_id, title, status, created_by, task_type, severity,
				    steps_to_reproduce, defect_of_task_id)
				VALUES (?, ?, ?, 'Bug', 'BACKLOG', ?, 'DEFECT', 'HIGH', '1. Open', ?)
				""", UUID.randomUUID(), f.org, f.project, owner, f.task);
	}

	@Test
	void existingRowsGetTheDefaults() throws Exception {
		Fixture f = fixture(seedProfile());
		assertThat(countRows("SELECT count(*) FROM brain.tasks WHERE id = ? AND task_type = 'TASK' "
				+ "AND testing_mode = 'DEFAULT'", f.task)).isEqualTo(1);
		assertThat(countRows("SELECT count(*) FROM brain.projects WHERE id = ? AND testing_required_for_code",
				f.project)).isEqualTo(1);
		assertThat(countRows("SELECT count(*) FROM brain.ai_runs WHERE id = ? AND run_mode = 'DEVELOP'", f.run))
			.isEqualTo(1);
	}

	@Test
	void aTaskIsInAtMostOneRelease() throws Exception {
		Fixture f = fixture(seedProfile());
		execute("UPDATE brain.tasks SET status = 'DONE' WHERE id = ?", f.task);
		UUID first = seedRelease(f, "v1");
		UUID second = seedRelease(f, "v2");
		execute("INSERT INTO brain.release_items (organization_id, release_id, task_id) VALUES (?, ?, ?)", f.org, first,
				f.task);
		assertThatThrownBy(() -> execute("INSERT INTO brain.release_items (organization_id, release_id, task_id) "
				+ "VALUES (?, ?, ?)", f.org, second, f.task))
			.isInstanceOfSatisfying(SQLException.class, ex -> assertThat(ex.getSQLState()).isEqualTo(UNIQUE_VIOLATION));
		assertThatThrownBy(() -> seedRelease(f, "V1"))
			.isInstanceOfSatisfying(SQLException.class, ex -> assertThat(ex.getSQLState()).isEqualTo(UNIQUE_VIOLATION));
	}

	@Test
	void releaseNotesRunsNeedNoTask() throws Exception {
		UUID owner = seedProfile();
		Fixture f = fixture(owner);
		execute("""
				INSERT INTO brain.ai_runs (id, organization_id, project_id, run_type, status, requested_by)
				VALUES (?, ?, ?, 'RELEASE_NOTES', 'SUCCEEDED', ?)
				""", UUID.randomUUID(), f.org, f.project, owner);
	}

	@Test
	void reviewsRecordTestingOutcomes() throws Exception {
		UUID owner = seedProfile();
		Fixture f = fixture(owner);
		for (String action : List.of("TESTING_PASSED", "TESTING_FAILED")) {
			execute("INSERT INTO brain.task_reviews (id, organization_id, project_id, task_id, task_version, actor_id, "
					+ "job_role_id, action) VALUES (?, ?, ?, ?, 0, ?, "
					+ "(SELECT responsible_job_role_id FROM brain.tasks WHERE id = ?), ?)",
					UUID.randomUUID(), f.org, f.project, f.task, owner, f.task, action);
		}
	}

	private record Fixture(UUID org, UUID project, UUID task, UUID run, UUID owner) {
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
				INSERT INTO brain.agent_definitions (id, organization_id, key, name, approver_job_role_id, created_by)
				VALUES (?, ?, 'BACKEND', 'Backend agent', ?, ?)
				""", agent, org, role, owner);
		execute("INSERT INTO brain.agent_definition_versions (id, organization_id, agent_id, version, role_prompt, "
				+ "allowed_tools, provider, model, output_kind, created_by) "
				+ "VALUES (?, ?, ?, 1, 'Prompt', ARRAY['list_tasks'], 'groq', 'm', 'DRAFT_CODE', ?)", version, org, agent,
				owner);
		UUID run = UUID.randomUUID();
		execute("""
				INSERT INTO brain.ai_runs (id, organization_id, project_id, run_type, status, task_id, agent_version_id,
				    contract_version, previous_task_status, requested_by)
				VALUES (?, ?, ?, 'AGENT', 'QUEUED', ?, ?, 1, 'TODO', ?)
				""", run, org, project, task, version, owner);
		return new Fixture(org, project, task, run, owner);
	}

	private static UUID seedRound(Fixture f, int number, String status) throws SQLException {
		UUID id = UUID.randomUUID();
		execute("""
				INSERT INTO brain.test_rounds (id, organization_id, project_id, task_id, round_number, status)
				VALUES (?, ?, ?, ?, ?, ?)
				""", id, f.org, f.project, f.task, number, status);
		return id;
	}

	private static UUID seedRelease(Fixture f, String name) throws SQLException {
		UUID id = UUID.randomUUID();
		execute("""
				INSERT INTO brain.releases (id, organization_id, project_id, name, status, created_by)
				VALUES (?, ?, ?, ?, 'DRAFT', ?)
				""", id, f.org, f.project, name, f.owner);
		return id;
	}

	private static List<UUID> ids(UUID user, UUID org, String sql) throws SQLException {
		List<UUID> found = new ArrayList<>();
		try (Connection app = appConnection()) {
			try (PreparedStatement statement = app.prepareStatement(
					"SELECT set_config('app.current_user_id', ?, false), set_config('app.current_org_id', ?, false)")) {
				statement.setString(1, user.toString());
				statement.setString(2, org.toString());
				statement.execute();
			}
			try (PreparedStatement statement = app.prepareStatement(sql); ResultSet rows = statement.executeQuery()) {
				while (rows.next()) {
					found.add(rows.getObject(1, UUID.class));
				}
			}
		}
		return found;
	}

}
