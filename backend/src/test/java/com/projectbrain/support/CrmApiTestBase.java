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
