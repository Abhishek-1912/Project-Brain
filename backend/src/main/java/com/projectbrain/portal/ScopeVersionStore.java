package com.projectbrain.portal;

import java.util.Optional;
import java.util.UUID;

import com.projectbrain.portal.PortalViews.ScopeVersionView;
import org.springframework.jdbc.core.simple.JdbcClient;
import org.springframework.stereotype.Component;

/** Scope versions as the team writes them. Every method must run inside an organization transaction. */
@Component
class ScopeVersionStore {

	private static final String SELECT = """
			SELECT id, project_id, number, summary, stories::text AS stories, status, sent_at, decided_by_name,
			    decided_at, decision_comment
			FROM brain.scope_versions WHERE organization_id = :orgId
			""";

	private final JdbcClient jdbc;

	ScopeVersionStore(JdbcClient jdbc) {
		this.jdbc = jdbc;
	}

	Optional<ScopeVersionView> find(UUID orgId, UUID id) {
		return jdbc.sql(SELECT + " AND id = :id")
			.param("orgId", orgId)
			.param("id", id)
			.query((row, n) -> PortalReadStore.scope(row))
			.optional();
	}

	/** The version's project and status, holding the row until the transaction ends. */
	Optional<Locked> lock(UUID orgId, UUID id) {
		return jdbc.sql("SELECT project_id, status FROM brain.scope_versions WHERE organization_id = :orgId AND id = :id "
				+ "FOR UPDATE")
			.param("orgId", orgId)
			.param("id", id)
			.query((row, n) -> new Locked(row.getObject("project_id", UUID.class), row.getString("status")))
			.optional();
	}

	/** Withdraws the project's open version, if any, and returns its id. */
	Optional<UUID> withdrawOpen(UUID orgId, UUID projectId, UUID by) {
		return jdbc.sql("""
				UPDATE brain.scope_versions SET status = 'WITHDRAWN', withdrawn_by = :by, withdrawn_at = now(),
				    version = version + 1
				WHERE organization_id = :orgId AND project_id = :projectId AND status = 'SENT'
				RETURNING id
				""")
			.param("orgId", orgId)
			.param("projectId", projectId)
			.param("by", by)
			.query(UUID.class)
			.optional();
	}

	void withdraw(UUID orgId, UUID id, UUID by) {
		jdbc.sql("""
				UPDATE brain.scope_versions SET status = 'WITHDRAWN', withdrawn_by = :by, withdrawn_at = now(),
				    version = version + 1
				WHERE organization_id = :orgId AND id = :id
				""")
			.param("orgId", orgId)
			.param("id", id)
			.param("by", by)
			.update();
	}

	int nextNumber(UUID orgId, UUID projectId) {
		return jdbc.sql("SELECT COALESCE(max(number), 0) + 1 FROM brain.scope_versions "
				+ "WHERE organization_id = :orgId AND project_id = :projectId")
			.param("orgId", orgId)
			.param("projectId", projectId)
			.query(Integer.class)
			.single();
	}

	void insert(UUID orgId, UUID id, UUID clientId, UUID projectId, int number, String summary, String storiesJson,
			UUID by) {
		jdbc.sql("""
				INSERT INTO brain.scope_versions (id, organization_id, client_id, project_id, number, summary, stories,
				    status, sent_by)
				VALUES (:id, :orgId, :clientId, :projectId, :number, :summary, CAST(:stories AS jsonb), 'SENT', :by)
				""")
			.param("id", id)
			.param("orgId", orgId)
			.param("clientId", clientId)
			.param("projectId", projectId)
			.param("number", number)
			.param("summary", summary)
			.param("stories", storiesJson)
			.param("by", by)
			.update();
	}

	record Locked(UUID projectId, String status) {
	}

}
