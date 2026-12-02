package com.projectbrain.profitability;

import java.math.BigDecimal;
import java.util.HashMap;
import java.util.Map;
import java.util.Optional;
import java.util.UUID;

import org.springframework.jdbc.core.simple.JdbcClient;
import org.springframework.stereotype.Component;

/** Per-project estimates, one row per project. Every method must run inside an organization transaction. */
@Component
class EstimateStore {

	private static final String SELECT = """
			SELECT developer, infrastructure, ai, version FROM brain.project_estimates
			WHERE organization_id = :orgId AND project_id = :projectId
			""";

	private final JdbcClient jdbc;

	EstimateStore(JdbcClient jdbc) {
		this.jdbc = jdbc;
	}

	Optional<Estimate> find(UUID orgId, UUID projectId) {
		return jdbc.sql(SELECT).param("orgId", orgId).param("projectId", projectId).query(EstimateStore::estimate)
			.optional();
	}

	/** Every project's estimates, by project id. */
	Map<UUID, Estimate> all(UUID orgId) {
		Map<UUID, Estimate> estimates = new HashMap<>();
		jdbc.sql("SELECT project_id, developer, infrastructure, ai, version FROM brain.project_estimates "
				+ "WHERE organization_id = :orgId")
			.param("orgId", orgId)
			.query((row, n) -> {
				estimates.put(row.getObject("project_id", UUID.class), estimate(row, n));
				return 0;
			})
			.list();
		return estimates;
	}

	Optional<Estimate> lock(UUID orgId, UUID projectId) {
		return jdbc.sql(SELECT + " FOR UPDATE").param("orgId", orgId).param("projectId", projectId)
			.query(EstimateStore::estimate).optional();
	}

	void save(UUID orgId, UUID projectId, Estimate e, UUID by) {
		jdbc.sql("""
				INSERT INTO brain.project_estimates (organization_id, project_id, developer, infrastructure, ai, updated_by,
				    version)
				VALUES (:orgId, :projectId, :developer, :infrastructure, :ai, :by, 1)
				ON CONFLICT (organization_id, project_id) DO UPDATE SET developer = :developer,
				    infrastructure = :infrastructure, ai = :ai, updated_by = :by, updated_at = now(),
				    version = brain.project_estimates.version + 1
				""")
			.param("orgId", orgId)
			.param("projectId", projectId)
			.param("developer", e.developer())
			.param("infrastructure", e.infrastructure())
			.param("ai", e.ai())
			.param("by", by)
			.update();
	}

	record Estimate(BigDecimal developer, BigDecimal infrastructure, BigDecimal ai, long version) {

		static final Estimate NONE = new Estimate(null, null, null, 0);

	}

	private static Estimate estimate(java.sql.ResultSet row, int n) throws java.sql.SQLException {
		return new Estimate(row.getBigDecimal("developer"), row.getBigDecimal("infrastructure"), row.getBigDecimal("ai"),
				row.getLong("version"));
	}

}
