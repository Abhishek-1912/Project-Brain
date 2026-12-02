package com.projectbrain.support;

import java.sql.SQLException;
import java.util.UUID;

import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.test.context.SpringBootTest;
import org.springframework.boot.webmvc.test.autoconfigure.AutoConfigureMockMvc;
import org.springframework.http.MediaType;
import org.springframework.test.context.TestPropertySource;
import org.springframework.test.web.servlet.MockMvc;
import org.springframework.test.web.servlet.ResultActions;
import org.springframework.test.web.servlet.request.MockMvcRequestBuilders;
import tools.jackson.databind.json.JsonMapper;

/** Shared setup for CRM and portal API tests: one organization with a user for each access role. */
@SpringBootTest
@AutoConfigureMockMvc
@TestPropertySource(properties = { "SUPABASE_URL=http://127.0.0.1:1", "APP_CORS_ALLOWED_ORIGINS=http://localhost:5173" })
public abstract class CrmApiTestBase extends TeamApiTestBase {

	protected final JsonMapper json = JsonMapper.builder().build();

	@Autowired
	protected MockMvc mvc;

	protected record Org(UUID id, UUID owner, UUID admin, UUID member, UUID viewer, UUID outsider) {

		public String path(String rest) {
			return ORGS + "/" + id + rest;
		}

	}

	protected static Org org() throws SQLException {
		UUID owner = seedProfile();
		UUID org = seedOrg(owner);
		return new Org(org, owner, seedMember(org, "ADMIN"), seedMember(org, "MEMBER"), seedMember(org, "VIEWER"),
				seedProfile());
	}

	protected static UUID seedClient(Org o, String name) throws SQLException {
		UUID id = UUID.randomUUID();
		execute("INSERT INTO brain.clients (id, organization_id, name, status, created_by) VALUES (?, ?, ?, 'ACTIVE', ?)",
				id, o.id(), name, o.owner());
		return id;
	}

	protected static UUID seedContact(Org o, UUID client, String name, String email) throws SQLException {
		UUID id = UUID.randomUUID();
		execute("INSERT INTO brain.contacts (id, organization_id, client_id, name, email) VALUES (?, ?, ?, ?, ?)", id,
				o.id(), client, name, email);
		return id;
	}

	protected static void linkProject(Org o, UUID client, UUID project) throws SQLException {
		execute("INSERT INTO brain.client_projects (organization_id, client_id, project_id, linked_by) "
				+ "VALUES (?, ?, ?, ?)", o.id(), client, project, o.owner());
	}

	/** A signed-up person who is a client user of the client, through a new contact with their email. */
	protected static UUID seedPortalUser(Org o, UUID client, String name) throws SQLException {
		UUID user = seedProfile();
		UUID contact = seedContact(o, client, name, emailOf(user));
		execute("INSERT INTO brain.client_users (organization_id, client_id, contact_id, user_id) VALUES (?, ?, ?, ?)",
				o.id(), client, contact, user);
		return user;
	}

	protected static UUID seedScope(Org o, UUID client, UUID project, int number, String status, String storiesJson)
			throws SQLException {
		UUID id = UUID.randomUUID();
		execute("INSERT INTO brain.scope_versions (id, organization_id, client_id, project_id, number, summary, stories, "
				+ "status, sent_by, decided_at, decided_by_name, decision_comment) VALUES (?, ?, ?, ?, ?, 'Summary "
				+ number + "', ?::jsonb, ?, ?, CASE WHEN ? IN ('APPROVED', 'CHANGES_REQUESTED') THEN now() END, "
				+ "CASE WHEN ? IN ('APPROVED', 'CHANGES_REQUESTED') THEN 'Asha' END, "
				+ "CASE WHEN ? = 'CHANGES_REQUESTED' THEN 'Please change' END)", id, o.id(), client, project, number,
				storiesJson, status, o.owner(), status, status, status);
		return id;
	}

	protected static UUID seedSignedOffRelease(Org o, UUID project, String name) throws SQLException {
		UUID id = UUID.randomUUID();
		execute("INSERT INTO brain.releases (id, organization_id, project_id, name, status, notes, created_by, "
				+ "signed_off_by, signed_off_at) VALUES (?, ?, ?, ?, 'SIGNED_OFF', 'Release notes', ?, ?, now())", id,
				o.id(), project, name, o.owner(), o.owner());
		return id;
	}

	protected static UUID seedAcceptance(Org o, UUID client, UUID project, UUID release) throws SQLException {
		UUID id = UUID.randomUUID();
		execute("INSERT INTO brain.release_acceptances (id, organization_id, client_id, project_id, release_id, "
				+ "release_name, release_notes, signed_off_at, status, sent_by) "
				+ "VALUES (?, ?, ?, ?, ?, 'v1', 'Release notes', now(), 'PENDING', ?)", id, o.id(), client, project,
				release, o.owner());
		return id;
	}

	/** A Phase 2 story of the project, with the requirement document and analysis it needs. */
	protected static UUID seedStory(Org o, UUID project, String title, String status) throws SQLException {
		UUID document = UUID.randomUUID();
		UUID run = UUID.randomUUID();
		UUID analysis = UUID.randomUUID();
		execute("INSERT INTO brain.requirement_documents (id, organization_id, project_id, name, media_type, size_bytes, "
				+ "sha256, extracted_text, dummy_data_confirmed, uploaded_by) "
				+ "VALUES (?, ?, ?, 'dummy.md', 'text/markdown', 5, ?, 'Dummy', true, ?)", document, o.id(), project,
				UUID.randomUUID().toString().replace("-", "").repeat(2), o.owner());
		execute("INSERT INTO brain.ai_runs (id, organization_id, project_id, document_id, run_type, status, "
				+ "requested_by) VALUES (?, ?, ?, ?, 'ANALYSIS', 'SUCCEEDED', ?)", run, o.id(), project, document,
				o.owner());
		execute("INSERT INTO brain.requirement_analyses (id, organization_id, document_id, analysis_version, ai_run_id, "
				+ "result, created_by) VALUES (?, ?, ?, 1, ?, CAST(? AS jsonb), ?)", analysis, o.id(), document, run,
				"{\"summary\":\"S\",\"features\":[],\"users\":[],\"gaps\":[],\"risks\":[]}", o.owner());
		UUID id = UUID.randomUUID();
		execute("INSERT INTO brain.story_drafts (id, organization_id, project_id, document_id, analysis_id, title, as_a, "
				+ "i_want, so_that, acceptance_criteria, priority, status) VALUES (?, ?, ?, ?, ?, ?, 'diner', 'to book', "
				+ "'I get a seat', '[\"Booking is saved\"]'::jsonb, 'HIGH', ?)", id, o.id(), project, document,
				analysis, title, status);
		return id;
	}

	protected static long audits(Org o, String action) throws SQLException {
		return countRows("SELECT count(*) FROM brain.audit_events WHERE organization_id = ? AND action = ?", o.id(),
				action);
	}

	/** Audit metadata as text, to check that it holds no personal or free text. */
	protected static long auditsMentioning(Org o, String text) throws SQLException {
		return countRows("SELECT count(*) FROM brain.audit_events WHERE organization_id = ? AND metadata::text LIKE ?",
				o.id(), "%" + text + "%");
	}

	protected ResultActions post(UUID user, String path, Object body) throws Exception {
		return mvc.perform(MockMvcRequestBuilders.post(path)
			.with(as(user))
			.contentType(MediaType.APPLICATION_JSON)
			.content(json.writeValueAsString(body)));
	}

	protected ResultActions patch(UUID user, String path, Object body) throws Exception {
		return mvc.perform(MockMvcRequestBuilders.patch(path)
			.with(as(user))
			.contentType(MediaType.APPLICATION_JSON)
			.content(json.writeValueAsString(body)));
	}

	protected ResultActions put(UUID user, String path, Object body) throws Exception {
		return mvc.perform(MockMvcRequestBuilders.put(path)
			.with(as(user))
			.contentType(MediaType.APPLICATION_JSON)
			.content(json.writeValueAsString(body)));
	}

	protected ResultActions get(UUID user, String path) throws Exception {
		return mvc.perform(MockMvcRequestBuilders.get(path).with(as(user)));
	}

	protected ResultActions delete(UUID user, String path) throws Exception {
		return mvc.perform(MockMvcRequestBuilders.delete(path).with(as(user)));
	}

	protected String idOf(ResultActions result) throws Exception {
		return json.readTree(result.andReturn().getResponse().getContentAsString()).get("id").asString();
	}

}
