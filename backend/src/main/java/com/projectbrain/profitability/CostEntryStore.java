package com.projectbrain.profitability;

import java.math.BigDecimal;
import java.sql.ResultSet;
import java.sql.SQLException;
import java.time.LocalDate;
import java.util.List;
import java.util.Optional;
import java.util.UUID;

import org.springframework.jdbc.core.simple.JdbcClient;
import org.springframework.stereotype.Component;

/** Cost entries. Every method must run inside an organization transaction. */
@Component
class CostEntryStore {

	private static final String SELECT = """
			SELECT id, project_id, incurred_on, kind, note, hours, hourly_rate, amount, version
			FROM brain.cost_entries WHERE organization_id = :orgId
			""";

	private final JdbcClient jdbc;

	CostEntryStore(JdbcClient jdbc) {
		this.jdbc = jdbc;
	}

	List<CostEntry> list(UUID orgId, UUID projectId) {
		return jdbc.sql(SELECT + " AND project_id = :projectId ORDER BY incurred_on DESC, created_at DESC LIMIT 500")
			.param("orgId", orgId)
			.param("projectId", projectId)
			.query((row, n) -> entry(row))
			.list();
	}

	Optional<CostEntry> lock(UUID orgId, UUID id) {
		return jdbc.sql(SELECT + " AND id = :id FOR UPDATE").param("orgId", orgId).param("id", id)
			.query((row, n) -> entry(row)).optional();
	}

	Optional<CostEntry> find(UUID orgId, UUID id) {
		return jdbc.sql(SELECT + " AND id = :id").param("orgId", orgId).param("id", id).query((row, n) -> entry(row))
			.optional();
	}

	void insert(UUID orgId, UUID id, UUID projectId, Fields f, UUID by) {
		jdbc.sql("""
				INSERT INTO brain.cost_entries (id, organization_id, project_id, incurred_on, kind, note, hours, hourly_rate,
				    amount, created_by)
				VALUES (:id, :orgId, :projectId, :incurredOn, :kind, :note, :hours, :hourlyRate, :amount, :by)
				""")
			.param("id", id)
			.param("orgId", orgId)
			.param("projectId", projectId)
			.param("incurredOn", f.incurredOn())
			.param("kind", f.kind())
			.param("note", f.note())
			.param("hours", f.hours())
			.param("hourlyRate", f.hourlyRate())
			.param("amount", f.amount())
			.param("by", by)
			.update();
	}

	void update(UUID orgId, UUID id, Fields f) {
		jdbc.sql("""
				UPDATE brain.cost_entries SET incurred_on = :incurredOn, kind = :kind, note = :note, hours = :hours,
				    hourly_rate = :hourlyRate, amount = :amount, updated_at = now(), version = version + 1
				WHERE organization_id = :orgId AND id = :id
				""")
			.param("orgId", orgId)
			.param("id", id)
			.param("incurredOn", f.incurredOn())
			.param("kind", f.kind())
			.param("note", f.note())
			.param("hours", f.hours())
			.param("hourlyRate", f.hourlyRate())
			.param("amount", f.amount())
			.update();
	}

	void delete(UUID orgId, UUID id) {
		jdbc.sql("DELETE FROM brain.cost_entries WHERE organization_id = :orgId AND id = :id")
			.param("orgId", orgId)
			.param("id", id)
			.update();
	}

	record CostEntry(UUID id, UUID projectId, LocalDate incurredOn, String kind, String note, BigDecimal hours,
			BigDecimal hourlyRate, BigDecimal amount, long version) {
	}

	/** The values to save: the amount is already worked out. */
	record Fields(LocalDate incurredOn, String kind, String note, BigDecimal hours, BigDecimal hourlyRate,
			BigDecimal amount) {
	}

	private static CostEntry entry(ResultSet row) throws SQLException {
		return new CostEntry(row.getObject("id", UUID.class), row.getObject("project_id", UUID.class),
				row.getObject("incurred_on", LocalDate.class), row.getString("kind"), row.getString("note"),
				row.getBigDecimal("hours"), row.getBigDecimal("hourly_rate"), row.getBigDecimal("amount"),
				row.getLong("version"));
	}

}
