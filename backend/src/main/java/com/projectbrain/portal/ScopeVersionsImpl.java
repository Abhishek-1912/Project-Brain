package com.projectbrain.portal;

import java.util.Optional;
import java.util.UUID;

import com.projectbrain.portal.api.ScopeVersions;
import org.springframework.jdbc.core.simple.JdbcClient;
import org.springframework.stereotype.Component;

@Component
class ScopeVersionsImpl implements ScopeVersions {

	private final JdbcClient jdbc;

	private final PortalAccessStore access;

	ScopeVersionsImpl(JdbcClient jdbc, PortalAccessStore access) {
		this.jdbc = jdbc;
		this.access = access;
	}

	@Override
	public Optional<ScopeVersionRef> find(UUID orgId, UUID scopeVersionId) {
		return jdbc.sql("SELECT id, project_id, number, status FROM brain.scope_versions "
				+ "WHERE organization_id = :orgId AND id = :id")
			.param("orgId", orgId)
			.param("id", scopeVersionId)
			.query((row, n) -> new ScopeVersionRef(row.getObject("id", UUID.class),
					row.getObject("project_id", UUID.class), row.getInt("number"), row.getString("status")))
			.optional();
	}

	@Override
	public boolean hasPortalAccess(UUID orgId, UUID clientId) {
		return access.anyClientUser(orgId, clientId);
	}

}
