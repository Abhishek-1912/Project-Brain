package com.projectbrain;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;

import java.sql.Connection;
import java.sql.PreparedStatement;
import java.sql.ResultSet;
import java.sql.SQLException;
import java.util.List;
import java.util.UUID;

import com.projectbrain.support.TeamApiTestBase;
import org.junit.jupiter.api.Test;

/** Phase 9 part A schema. Tenant and portal cases connect as brain_app, so row-level security and grants apply. */
class CrmPortalSchemaTest extends TeamApiTestBase {

	private static final String CHECK_VIOLATION = "23514";

	private static final String UNIQUE_VIOLATION = "23505";

	private static final String NO_PRIVILEGE = "42501";

	private static final List<String> NEW_TABLES = List.of("leads", "clients", "contacts", "opportunities",
			"follow_ups", "client_projects", "client_portal_invites", "client_users", "scope_versions",
			"release_acceptances");

	@Test
	void newTablesForceRowLevelSecurity() throws Exception {
		assertThat(countRows("""
				SELECT count(*) FROM pg_class c JOIN pg_namespace n ON n.oid = c.relnamespace
				WHERE n.nspname = 'brain' AND c.relrowsecurity AND c.relforcerowsecurity AND c.relname = ANY (?)
				""", (Object) NEW_TABLES.toArray(String[]::new))).isEqualTo(NEW_TABLES.size());
	}

	@Test
	void everyNewTableHidesOtherOrganizations() throws Exception {
		UUID owner = seedProfile();
		UUID org = seedOrg(owner);
		Fixture other = fixture();
		seedLead(other, "NEW", null);
		execute("INSERT INTO brain.opportunities (id, organization_id, client_id, title, stage, created_by) "
				+ "VALUES (?, ?, ?, 'Website', 'OPEN', ?)", UUID.randomUUID(), other.org, other.client, other.owner);
		execute("INSERT INTO brain.follow_ups (id, organization_id, client_id, kind, summary, happened_at, created_by) "
				+ "VALUES (?, ?, ?, 'CALL', 'Intro call', now(), ?)", UUID.randomUUID(), other.org, other.client,
				other.owner);
		execute("INSERT INTO brain.client_portal_invites (id, organization_id, client_id, contact_id, email, token_hash, "
				+ "created_by, expires_at) VALUES (?, ?, ?, ?, 'c@example.test', ?, ?, now() + interval '7 days')",
				UUID.randomUUID(), other.org, other.client, other.contact, "a".repeat(64), other.owner);
		seedScope(other, 1, "SENT");
		seedAcceptance(other);

		for (String table : NEW_TABLES) {
			String sql = "SELECT count(*) FROM brain." + table + " WHERE organization_id = '" + other.org + "'";
			assertThat(countAs(owner, org.toString(), "", sql)).as(table).isZero();
			assertThat(countAs(other.owner, other.org.toString(), "", sql)).as(table).isPositive();
		}
	}

	@Test
	void aPortalContextSeesNoInternalRows() throws Exception {
		Fixture f = fixture();
		seedLead(f, "NEW", null);
		for (String table : List.of("tasks", "projects", "releases", "story_drafts", "ai_runs", "audit_events", "leads",
				"clients", "contacts", "client_projects", "organization_members")) {
			assertThat(countAs(f.portalUser, "", f.client.toString(), "SELECT count(*) FROM brain." + table))
				.as(table)
				.isZero();
		}
	}

	@Test
	void aClientUserReadsOnlyItsOwnClientsScopeVersions() throws Exception {
		Fixture a = fixture();
		Fixture b = fixture();
		seedScope(a, 1, "SENT");
		seedScope(b, 1, "SENT");
		seedAcceptance(a);
		String scopes = "SELECT count(*) FROM brain.scope_versions";
		String acceptances = "SELECT count(*) FROM brain.release_acceptances";
		assertThat(countAs(a.portalUser, "", a.client.toString(), scopes)).isEqualTo(1);
		assertThat(countAs(a.portalUser, "", a.client.toString(), acceptances)).isEqualTo(1);
		assertThat(countAs(a.portalUser, "", b.client.toString(), scopes)).isZero();
		assertThat(countAs(b.portalUser, "", b.client.toString(), acceptances)).isZero();
	}

	@Test
	void anUnlinkedProjectsScopeIsHiddenFromThePortal() throws Exception {
		Fixture f = fixture();
		seedScope(f, 1, "APPROVED");
		execute("DELETE FROM brain.client_projects WHERE project_id = ?", f.project);
		assertThat(countAs(f.portalUser, "", f.client.toString(), "SELECT count(*) FROM brain.scope_versions"))
			.isZero();
	}

	@Test
	void aProjectHasAtMostOneSentScopeVersion() throws Exception {
		Fixture f = fixture();
		seedScope(f, 1, "APPROVED");
		seedScope(f, 2, "SENT");
		assertThatThrownBy(() -> seedScope(f, 3, "SENT"))
			.isInstanceOfSatisfying(SQLException.class, ex -> assertThat(ex.getSQLState()).isEqualTo(UNIQUE_VIOLATION));
	}

	@Test
	void aProjectBelongsToAtMostOneClient() throws Exception {
		Fixture f = fixture();
		UUID second = seedClient(f.org, f.owner, "Second client");
		assertThatThrownBy(() -> execute("INSERT INTO brain.client_projects (organization_id, client_id, project_id, "
				+ "linked_by) VALUES (?, ?, ?, ?)", f.org, second, f.project, f.owner))
			.isInstanceOfSatisfying(SQLException.class, ex -> assertThat(ex.getSQLState()).isEqualTo(UNIQUE_VIOLATION));
	}

	@Test
	void clientNamesAreUniqueIgnoringCase() throws Exception {
		Fixture f = fixture();
		assertThatThrownBy(() -> seedClient(f.org, f.owner, "ACME LTD"))
			.isInstanceOfSatisfying(SQLException.class, ex -> assertThat(ex.getSQLState()).isEqualTo(UNIQUE_VIOLATION));
	}

	@Test
	void aLostLeadNeedsAReasonAndAWonLeadAClient() throws Exception {
		Fixture f = fixture();
		assertThatThrownBy(() -> seedLead(f, "LOST", null))
			.isInstanceOfSatisfying(SQLException.class, ex -> assertThat(ex.getSQLState()).isEqualTo(CHECK_VIOLATION));
		assertThatThrownBy(() -> seedLead(f, "WON", null))
			.isInstanceOfSatisfying(SQLException.class, ex -> assertThat(ex.getSQLState()).isEqualTo(CHECK_VIOLATION));
		seedLead(f, "WON", f.client);
	}

	@Test
	void followUpsAreAppendOnlyForTheApp() throws Exception {
		Fixture f = fixture();
		UUID followUp = UUID.randomUUID();
		execute("INSERT INTO brain.follow_ups (id, organization_id, client_id, kind, summary, happened_at, created_by) "
				+ "VALUES (?, ?, ?, 'NOTE', 'First', now(), ?)", followUp, f.org, f.client, f.owner);
		String org = f.org.toString();
		assertThatThrownBy(() -> countAs(f.owner, org, "",
				"WITH x AS (UPDATE brain.follow_ups SET summary = 'Changed' RETURNING 1) SELECT count(*) FROM x"))
			.isInstanceOfSatisfying(SQLException.class, ex -> assertThat(ex.getSQLState()).isEqualTo(NO_PRIVILEGE));
		assertThatThrownBy(() -> countAs(f.owner, org, "",
				"WITH x AS (DELETE FROM brain.follow_ups RETURNING 1) SELECT count(*) FROM x"))
			.isInstanceOfSatisfying(SQLException.class, ex -> assertThat(ex.getSQLState()).isEqualTo(NO_PRIVILEGE));
	}

	@Test
	void portalProjectsCountsStoriesDoneByTheirTasks() throws Exception {
		Fixture f = fixture();
		UUID doneTask = seedTask(f, "DONE");
		UUID openTask = seedTask(f, "TODO");
		UUID deletedTask = seedTask(f, "DONE");
		seedStory(f, "CONVERTED", doneTask);
		seedStory(f, "CONVERTED", openTask);
		seedStory(f, "CONVERTED", deletedTask);
		seedStory(f, "APPROVED", null);
		seedStory(f, "DRAFT", null);
		execute("DELETE FROM brain.tasks WHERE id = ?", deletedTask);

		assertThat(portalProgress(f)).containsExactly(4L, 1L);
	}

	@Test
	void portalProjectsUsesTheLatestApprovedScope() throws Exception {
		Fixture f = fixture();
		UUID doneTask = seedTask(f, "DONE");
		UUID done = seedStory(f, "CONVERTED", doneTask);
		UUID open = seedStory(f, "APPROVED", null);
		seedStory(f, "APPROVED", null);
		execute("INSERT INTO brain.scope_versions (id, organization_id, client_id, project_id, number, summary, stories, "
				+ "status, sent_by, decided_at) VALUES (?, ?, ?, ?, 1, 'Scope', ?::jsonb, 'APPROVED', ?, now())", UUID.randomUUID(), f.org,
				f.client, f.project, "[{\"id\":\"" + done + "\"},{\"id\":\"" + open + "\"}]", f.owner);

		assertThat(portalProgress(f)).containsExactly(2L, 1L);
	}

	@Test
	void portalAccessEndsWhenTheClientIsArchived() throws Exception {
		Fixture f = fixture();
		assertThat(portalClientOrg(f)).isEqualTo(f.org.toString());
		execute("UPDATE brain.clients SET status = 'ARCHIVED' WHERE id = ?", f.client);
		assertThat(portalClientOrg(f)).isNull();
		execute("UPDATE brain.clients SET status = 'ACTIVE' WHERE id = ?", f.client);
		assertThat(portalClientOrg(f)).isEqualTo(f.org.toString());
	}

	private record Fixture(UUID owner, UUID org, UUID project, UUID client, UUID contact, UUID portalUser) {
	}

	private static Fixture fixture() throws SQLException {
		UUID owner = seedProfile();
		UUID org = seedOrg(owner);
		UUID project = seedProject(org, owner, "ACTIVE");
		UUID client = seedClient(org, owner, "Acme Ltd");
		UUID contact = UUID.randomUUID();
		execute("INSERT INTO brain.contacts (id, organization_id, client_id, name, email) VALUES (?, ?, ?, 'Asha', ?)",
				contact, org, client, "asha@example.test");
		execute("INSERT INTO brain.client_projects (organization_id, client_id, project_id, linked_by) "
				+ "VALUES (?, ?, ?, ?)", org, client, project, owner);
		UUID portalUser = seedProfile();
		execute("INSERT INTO brain.client_users (organization_id, client_id, contact_id, user_id) VALUES (?, ?, ?, ?)",
				org, client, contact, portalUser);
		return new Fixture(owner, org, project, client, contact, portalUser);
	}

	private static UUID seedClient(UUID org, UUID owner, String name) throws SQLException {
		UUID id = UUID.randomUUID();
		execute("INSERT INTO brain.clients (id, organization_id, name, status, created_by) VALUES (?, ?, ?, 'ACTIVE', ?)",
				id, org, name, owner);
		return id;
	}

	private static void seedLead(Fixture f, String status, UUID client) throws SQLException {
		execute("INSERT INTO brain.leads (id, organization_id, company_name, status, client_id, created_by) "
				+ "VALUES (?, ?, 'Lead Co', ?, ?, ?)", UUID.randomUUID(), f.org, status, client, f.owner);
	}

	private static void seedScope(Fixture f, int number, String status) throws SQLException {
		execute("INSERT INTO brain.scope_versions (id, organization_id, client_id, project_id, number, summary, stories, "
				+ "status, sent_by, decided_at) VALUES (?, ?, ?, ?, ?, 'Scope', '[]'::jsonb, ?, ?, "
				+ "CASE WHEN ? IN ('APPROVED', 'CHANGES_REQUESTED') THEN now() END)", UUID.randomUUID(), f.org,
				f.client, f.project, number, status, f.owner, status);
	}

	private static void seedAcceptance(Fixture f) throws SQLException {
		UUID release = UUID.randomUUID();
		execute("INSERT INTO brain.releases (id, organization_id, project_id, name, status, created_by, signed_off_by, "
				+ "signed_off_at) VALUES (?, ?, ?, 'v1', 'SIGNED_OFF', ?, ?, now())", release, f.org, f.project, f.owner,
				f.owner);
		execute("INSERT INTO brain.release_acceptances (id, organization_id, client_id, project_id, release_id, "
				+ "release_name, release_notes, signed_off_at, status, sent_by) "
				+ "VALUES (?, ?, ?, ?, ?, 'v1', 'Notes', now(), 'PENDING', ?)", UUID.randomUUID(), f.org, f.client,
				f.project, release, f.owner);
	}

	private static UUID seedTask(Fixture f, String status) throws SQLException {
		UUID id = UUID.randomUUID();
		execute("INSERT INTO brain.tasks (id, organization_id, project_id, title, status, created_by) "
				+ "VALUES (?, ?, ?, 'Task', ?, ?)", id, f.org, f.project, status, f.owner);
		return id;
	}

	private static UUID seedStory(Fixture f, String status, UUID task) throws SQLException {
		UUID document = UUID.randomUUID();
		UUID analysis = UUID.randomUUID();
		UUID run = UUID.randomUUID();
		execute("INSERT INTO brain.requirement_documents (id, organization_id, project_id, name, media_type, size_bytes, "
				+ "sha256, extracted_text, dummy_data_confirmed, uploaded_by) "
				+ "VALUES (?, ?, ?, 'dummy.md', 'text/markdown', 5, ?, 'Dummy', true, ?)", document, f.org, f.project,
				UUID.randomUUID().toString().replace("-", "").repeat(2), f.owner);
		execute("INSERT INTO brain.ai_runs (id, organization_id, project_id, document_id, run_type, status, "
				+ "requested_by) VALUES (?, ?, ?, ?, 'ANALYSIS', 'SUCCEEDED', ?)", run, f.org, f.project, document,
				f.owner);
		execute("INSERT INTO brain.requirement_analyses (id, organization_id, document_id, analysis_version, ai_run_id, "
				+ "result, created_by) VALUES (?, ?, ?, 1, ?, CAST(? AS jsonb), ?)", analysis, f.org, document, run,
				"{\"summary\":\"S\",\"features\":[],\"users\":[],\"gaps\":[],\"risks\":[]}", f.owner);
		UUID id = UUID.randomUUID();
		execute("INSERT INTO brain.story_drafts (id, organization_id, project_id, document_id, analysis_id, title, as_a, "
				+ "i_want, so_that, acceptance_criteria, priority, status, task_id) "
				+ "VALUES (?, ?, ?, ?, ?, 'Story', 'user', 'thing', 'value', '[]'::jsonb, 'MEDIUM', ?, ?)", id, f.org,
				f.project, document, analysis, status, task);
		return id;
	}

	private static List<Long> portalProgress(Fixture f) throws SQLException {
		try (Connection app = appConnection()) {
			setContext(app, f.portalUser, "", f.client.toString());
			try (PreparedStatement statement = app
				.prepareStatement("SELECT stories_total, stories_done FROM brain.portal_projects()");
					ResultSet rows = statement.executeQuery()) {
				assertThat(rows.next()).isTrue();
				return List.of(rows.getLong(1), rows.getLong(2));
			}
		}
	}

	private static String portalClientOrg(Fixture f) throws SQLException {
		try (Connection app = appConnection()) {
			setContext(app, f.portalUser, "", "");
			try (PreparedStatement statement = app.prepareStatement("SELECT brain.portal_client_org(?)::text")) {
				statement.setObject(1, f.client);
				try (ResultSet rows = statement.executeQuery()) {
					rows.next();
					return rows.getString(1);
				}
			}
		}
	}

	private static long countAs(UUID user, String org, String client, String sql) throws SQLException {
		try (Connection app = appConnection()) {
			setContext(app, user, org, client);
			try (PreparedStatement statement = app.prepareStatement(sql); ResultSet rows = statement.executeQuery()) {
				rows.next();
				return rows.getLong(1);
			}
		}
	}

	private static void setContext(Connection app, UUID user, String org, String client) throws SQLException {
		try (PreparedStatement statement = app.prepareStatement("SELECT set_config('app.current_user_id', ?, false), "
				+ "set_config('app.current_org_id', ?, false), set_config('app.current_client_id', ?, false)")) {
			statement.setString(1, user.toString());
			statement.setString(2, org);
			statement.setString(3, client);
			statement.execute();
		}
	}

}
