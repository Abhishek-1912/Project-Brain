package com.projectbrain.profitability;

import java.math.BigDecimal;
import java.util.Optional;
import java.util.UUID;

import org.springframework.jdbc.core.simple.JdbcClient;
import org.springframework.stereotype.Component;

/** The one US dollar to rupee rate of an organization. Every method must run inside an organization transaction. */
@Component
class ExchangeRateStore {

	private final JdbcClient jdbc;

	ExchangeRateStore(JdbcClient jdbc) {
		this.jdbc = jdbc;
	}

	Optional<BigDecimal> rate(UUID orgId) {
		return jdbc.sql("SELECT usd_to_inr_rate FROM brain.profitability_settings WHERE organization_id = :orgId")
			.param("orgId", orgId)
			.query(BigDecimal.class)
			.optional();
	}

	Optional<Saved> lock(UUID orgId) {
		return jdbc.sql("SELECT usd_to_inr_rate, version FROM brain.profitability_settings "
				+ "WHERE organization_id = :orgId FOR UPDATE")
			.param("orgId", orgId)
			.query((row, n) -> new Saved(row.getBigDecimal("usd_to_inr_rate"), row.getLong("version")))
			.optional();
	}

	Saved find(UUID orgId) {
		return jdbc.sql("SELECT usd_to_inr_rate, version FROM brain.profitability_settings WHERE organization_id = :orgId")
			.param("orgId", orgId)
			.query((row, n) -> new Saved(row.getBigDecimal("usd_to_inr_rate"), row.getLong("version")))
			.optional()
			.orElse(new Saved(null, 0));
	}

	void save(UUID orgId, BigDecimal rate, UUID by) {
		jdbc.sql("""
				INSERT INTO brain.profitability_settings (organization_id, usd_to_inr_rate, updated_by, version)
				VALUES (:orgId, :rate, :by, 1)
				ON CONFLICT (organization_id) DO UPDATE SET usd_to_inr_rate = :rate, updated_by = :by, updated_at = now(),
				    version = brain.profitability_settings.version + 1
				""").param("orgId", orgId).param("rate", rate).param("by", by).update();
	}

	record Saved(BigDecimal rate, long version) {
	}

}
