package com.projectbrain.portal;

import java.sql.ResultSet;
import java.sql.SQLException;
import java.time.OffsetDateTime;
import java.util.List;
import java.util.UUID;

import com.projectbrain.portal.PortalViews.PortalProject;
import com.projectbrain.portal.PortalViews.ReleaseAcceptanceView;
import com.projectbrain.portal.PortalViews.ScopeVersionView;
import org.springframework.jdbc.core.simple.JdbcClient;
import org.springframework.stereotype.Component;
import tools.jackson.databind.json.JsonMapper;

/**
 * Scope versions and release acceptances of a project. Row-level security decides which rows exist: inside PortalTx
 * only the current client's rows for projects still linked to it, inside OrgTx the organization's rows.
 */
@Component
class PortalReadStore {

	private static final JsonMapper JSON = JsonMapper.builder().build();

	private final JdbcClient jdbc;

	PortalReadStore(JdbcClient jdbc) {
		this.jdbc = jdbc;
	}

	/** Must run inside PortalTx.inClient. */
	List<PortalProject> portalProjects() {
		return jdbc.sql("SELECT project_id, name, status, stories_total, stories_done FROM brain.portal_projects()")
			.query((row, n) -> new PortalProject(row.getObject("project_id", UUID.class), row.getString("name"),
					row.getString("status"), row.getInt("stories_total"), row.getInt("stories_done")))
			.list();
	}

	List<ScopeVersionView> scopeVersions(UUID projectId) {
		return jdbc.sql("""
				SELECT id, number, summary, stories::text AS stories, status, sent_at, decided_by_name, decided_at,
				    decision_comment
				FROM brain.scope_versions WHERE project_id = :projectId ORDER BY number DESC
				""")
			.param("projectId", projectId)
			.query((row, n) -> scope(row))
			.list();
	}

	List<ReleaseAcceptanceView> releaseAcceptances(UUID projectId) {
		return jdbc.sql("""
				SELECT id, release_name, release_notes, signed_off_at, status, sent_at, decided_by_name, decided_at,
				    decision_comment
				FROM brain.release_acceptances WHERE project_id = :projectId ORDER BY sent_at DESC, id
				""")
			.param("projectId", projectId)
			.query((row, n) -> acceptance(row))
			.list();
	}

	static ScopeVersionView scope(ResultSet row) throws SQLException {
		return new ScopeVersionView(row.getObject("id", UUID.class), row.getInt("number"), row.getString("summary"),
				JSON.readTree(row.getString("stories")), row.getString("status"),
				row.getObject("sent_at", OffsetDateTime.class), row.getString("decided_by_name"),
				row.getObject("decided_at", OffsetDateTime.class), row.getString("decision_comment"));
	}

	static ReleaseAcceptanceView acceptance(ResultSet row) throws SQLException {
		return new ReleaseAcceptanceView(row.getObject("id", UUID.class), row.getString("release_name"),
				row.getString("release_notes"), row.getObject("signed_off_at", OffsetDateTime.class),
				row.getString("status"), row.getObject("sent_at", OffsetDateTime.class),
				row.getString("decided_by_name"), row.getObject("decided_at", OffsetDateTime.class),
				row.getString("decision_comment"));
	}

}
