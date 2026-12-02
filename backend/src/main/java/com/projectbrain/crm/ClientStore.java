package com.projectbrain.crm;

import java.sql.ResultSet;
import java.sql.SQLException;
import java.time.OffsetDateTime;
import java.util.HashMap;
import java.util.List;
import java.util.Map;
import java.util.Optional;
import java.util.UUID;

import com.projectbrain.crm.api.ClientDirectory.ClientRef;
import com.projectbrain.crm.api.ClientDirectory.ContactRef;
import org.springframework.jdbc.core.simple.JdbcClient;
import org.springframework.stereotype.Component;

/** Clients, contacts and client-project links. Every method must run inside an organization transaction. */
@Component
class ClientStore {

	private static final String CLIENT = """
			SELECT id, name, status, notes, lead_id, billing_address, tax_id, created_at, updated_at, version
			FROM brain.clients WHERE organization_id = :orgId
			""";

	private static final String CONTACT = """
			SELECT id, client_id, name, email, phone, job_title, version
			FROM brain.contacts WHERE organization_id = :orgId
			""";

	private final JdbcClient jdbc;

	ClientStore(JdbcClient jdbc) {
		this.jdbc = jdbc;
	}

	List<ClientSummary> list(UUID orgId) {
		return jdbc.sql("""
				SELECT c.id, c.name, c.status, c.version,
				    (SELECT count(*) FROM brain.contacts k WHERE k.organization_id = c.organization_id AND k.client_id = c.id)
				        AS contact_count,
				    (SELECT count(*) FROM brain.client_projects p
				     WHERE p.organization_id = c.organization_id AND p.client_id = c.id) AS project_count
				FROM brain.clients c WHERE c.organization_id = :orgId
				ORDER BY c.status, lower(c.name) LIMIT 500
				""")
			.param("orgId", orgId)
			.query((row, n) -> new ClientSummary(row.getObject("id", UUID.class), row.getString("name"),
					row.getString("status"), row.getInt("contact_count"), row.getInt("project_count"),
					row.getLong("version")))
			.list();
	}

	Optional<ClientView> find(UUID orgId, UUID id) {
		return jdbc.sql(CLIENT + " AND id = :id").param("orgId", orgId).param("id", id).query((row, n) -> client(row))
			.optional();
	}

	Optional<ClientView> lock(UUID orgId, UUID id) {
		return jdbc.sql(CLIENT + " AND id = :id FOR UPDATE")
			.param("orgId", orgId)
			.param("id", id)
			.query((row, n) -> client(row))
			.optional();
	}

	/** Whether another client of the organization already uses this name, ignoring case. */
	boolean nameTaken(UUID orgId, String name, UUID exceptId) {
		return jdbc.sql("""
				SELECT EXISTS (SELECT 1 FROM brain.clients
				               WHERE organization_id = :orgId AND lower(name) = lower(:name)
				                 AND (CAST(:exceptId AS uuid) IS NULL OR id <> :exceptId))
				""")
			.param("orgId", orgId)
			.param("name", name)
			.param("exceptId", exceptId)
			.query(Boolean.class)
			.single();
	}

	void insert(UUID orgId, UUID id, String name, String notes, UUID leadId, UUID by) {
		jdbc.sql("""
				INSERT INTO brain.clients (id, organization_id, name, status, notes, lead_id, created_by)
				VALUES (:id, :orgId, :name, 'ACTIVE', :notes, :leadId, :by)
				""")
			.param("id", id)
			.param("orgId", orgId)
			.param("name", name)
			.param("notes", notes)
			.param("leadId", leadId)
			.param("by", by)
			.update();
	}

	void update(UUID orgId, UUID id, String name, String notes, String status, String billingAddress, String taxId) {
		jdbc.sql("""
				UPDATE brain.clients SET name = :name, notes = :notes, status = :status, billing_address = :billingAddress,
				    tax_id = :taxId, updated_at = now(),
				    version = version + 1
				WHERE organization_id = :orgId AND id = :id
				""")
			.param("orgId", orgId)
			.param("id", id)
			.param("name", name)
			.param("notes", notes)
			.param("status", status)
			.param("billingAddress", billingAddress)
			.param("taxId", taxId)
			.update();
	}

	List<ContactView> contacts(UUID orgId, UUID clientId) {
		return jdbc.sql(CONTACT + " AND client_id = :clientId ORDER BY lower(name), id")
			.param("orgId", orgId)
			.param("clientId", clientId)
			.query((row, n) -> contact(row))
			.list();
	}

	Optional<ContactView> contact(UUID orgId, UUID id) {
		return jdbc.sql(CONTACT + " AND id = :id").param("orgId", orgId).param("id", id).query((row, n) -> contact(row))
			.optional();
	}

	Optional<ContactView> lockContact(UUID orgId, UUID id) {
		return jdbc.sql(CONTACT + " AND id = :id FOR UPDATE")
			.param("orgId", orgId)
			.param("id", id)
			.query((row, n) -> contact(row))
			.optional();
	}

	void insertContact(UUID orgId, UUID id, UUID clientId, ContactFields fields) {
		jdbc.sql("""
				INSERT INTO brain.contacts (id, organization_id, client_id, name, email, phone, job_title)
				VALUES (:id, :orgId, :clientId, :name, :email, :phone, :jobTitle)
				""")
			.param("id", id)
			.param("orgId", orgId)
			.param("clientId", clientId)
			.param("name", fields.name())
			.param("email", fields.email())
			.param("phone", fields.phone())
			.param("jobTitle", fields.jobTitle())
			.update();
	}

	void updateContact(UUID orgId, UUID id, ContactFields fields) {
		jdbc.sql("""
				UPDATE brain.contacts SET name = :name, email = :email, phone = :phone, job_title = :jobTitle,
				    updated_at = now(), version = version + 1
				WHERE organization_id = :orgId AND id = :id
				""")
			.param("orgId", orgId)
			.param("id", id)
			.param("name", fields.name())
			.param("email", fields.email())
			.param("phone", fields.phone())
			.param("jobTitle", fields.jobTitle())
			.update();
	}

	void deleteContact(UUID orgId, UUID id) {
		jdbc.sql("DELETE FROM brain.contacts WHERE organization_id = :orgId AND id = :id")
			.param("orgId", orgId)
			.param("id", id)
			.update();
	}

	List<ProjectRef> projects(UUID orgId, UUID clientId) {
		return jdbc.sql("""
				SELECT p.id, p.name, p.status FROM brain.client_projects cp
				JOIN brain.projects p ON p.organization_id = cp.organization_id AND p.id = cp.project_id
				WHERE cp.organization_id = :orgId AND cp.client_id = :clientId
				ORDER BY lower(p.name), p.id
				""")
			.param("orgId", orgId)
			.param("clientId", clientId)
			.query((row, n) -> new ProjectRef(row.getObject("id", UUID.class), row.getString("name"),
					row.getString("status")))
			.list();
	}

	Optional<ClientRef> clientOfProject(UUID orgId, UUID projectId) {
		return jdbc.sql("""
				SELECT c.id, c.name, c.status, c.billing_address, c.tax_id FROM brain.client_projects cp
				JOIN brain.clients c ON c.organization_id = cp.organization_id AND c.id = cp.client_id
				WHERE cp.organization_id = :orgId AND cp.project_id = :projectId
				""")
			.param("orgId", orgId)
			.param("projectId", projectId)
			.query((row, n) -> ref(row))
			.optional();
	}

	Map<UUID, String> clientNamesByProject(UUID orgId) {
		Map<UUID, String> names = new HashMap<>();
		jdbc.sql("""
				SELECT cp.project_id, c.name FROM brain.client_projects cp
				JOIN brain.clients c ON c.organization_id = cp.organization_id AND c.id = cp.client_id
				WHERE cp.organization_id = :orgId
				""")
			.param("orgId", orgId)
			.query((row, n) -> {
				names.put(row.getObject("project_id", UUID.class), row.getString("name"));
				return 0;
			})
			.list();
		return names;
	}

	Optional<ClientRef> clientRef(UUID orgId, UUID clientId) {
		return jdbc.sql("SELECT id, name, status, billing_address, tax_id FROM brain.clients WHERE organization_id = :orgId AND id = :id")
			.param("orgId", orgId)
			.param("id", clientId)
			.query((row, n) -> ref(row))
			.optional();
	}

	void link(UUID orgId, UUID clientId, UUID projectId, UUID by) {
		jdbc.sql("""
				INSERT INTO brain.client_projects (organization_id, client_id, project_id, linked_by)
				VALUES (:orgId, :clientId, :projectId, :by)
				""")
			.param("orgId", orgId)
			.param("clientId", clientId)
			.param("projectId", projectId)
			.param("by", by)
			.update();
	}

	int unlink(UUID orgId, UUID clientId, UUID projectId) {
		return jdbc.sql("DELETE FROM brain.client_projects WHERE organization_id = :orgId AND client_id = :clientId "
				+ "AND project_id = :projectId")
			.param("orgId", orgId)
			.param("clientId", clientId)
			.param("projectId", projectId)
			.update();
	}

	record ClientView(UUID id, String name, String status, String notes, UUID leadId, String billingAddress, String taxId,
			OffsetDateTime createdAt,
			OffsetDateTime updatedAt, long version) {
	}

	record ClientSummary(UUID id, String name, String status, int contactCount, int projectCount, long version) {
	}

	record ContactView(UUID id, UUID clientId, String name, String email, String phone, String jobTitle,
			long version) {

		ContactRef ref() {
			return new ContactRef(id, clientId, name, email);
		}

	}

	record ContactFields(String name, String email, String phone, String jobTitle) {
	}

	record ProjectRef(UUID id, String name, String status) {
	}

	private static ClientRef ref(ResultSet row) throws SQLException {
		return new ClientRef(row.getObject("id", UUID.class), row.getString("name"),
				"ACTIVE".equals(row.getString("status")), row.getString("billing_address"), row.getString("tax_id"));
	}

	private static ClientView client(ResultSet row) throws SQLException {
		return new ClientView(row.getObject("id", UUID.class), row.getString("name"), row.getString("status"),
				row.getString("notes"), row.getObject("lead_id", UUID.class), row.getString("billing_address"), row.getString("tax_id"),
				row.getObject("created_at", OffsetDateTime.class), row.getObject("updated_at", OffsetDateTime.class),
				row.getLong("version"));
	}

	private static ContactView contact(ResultSet row) throws SQLException {
		return new ContactView(row.getObject("id", UUID.class), row.getObject("client_id", UUID.class),
				row.getString("name"), row.getString("email"), row.getString("phone"), row.getString("job_title"),
				row.getLong("version"));
	}

}
