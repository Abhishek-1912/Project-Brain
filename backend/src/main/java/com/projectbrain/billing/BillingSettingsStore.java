package com.projectbrain.billing;

import java.math.BigDecimal;
import java.sql.ResultSet;
import java.sql.SQLException;
import java.util.Optional;
import java.util.UUID;

import org.springframework.jdbc.core.simple.JdbcClient;
import org.springframework.stereotype.Component;

/** Billing settings, one row per organization. Every method must run inside an organization transaction. */
@Component
class BillingSettingsStore {

	private static final String SELECT = """
			SELECT legal_name, address, tax_id, payment_instructions, default_currency, default_tax_label,
			    default_tax_percent, payment_terms_days, version
			FROM brain.billing_settings WHERE organization_id = :orgId
			""";

	private final JdbcClient jdbc;

	BillingSettingsStore(JdbcClient jdbc) {
		this.jdbc = jdbc;
	}

	/** The saved settings, or the defaults when nothing is saved yet. */
	Settings find(UUID orgId) {
		return jdbc.sql(SELECT).param("orgId", orgId).query((row, n) -> settings(row)).optional()
			.orElse(Settings.DEFAULTS);
	}

	Optional<Settings> lock(UUID orgId) {
		return jdbc.sql(SELECT + " FOR UPDATE").param("orgId", orgId).query((row, n) -> settings(row)).optional();
	}

	void save(UUID orgId, Settings s, UUID by) {
		jdbc.sql("""
				INSERT INTO brain.billing_settings (organization_id, legal_name, address, tax_id, payment_instructions,
				    default_currency, default_tax_label, default_tax_percent, payment_terms_days, updated_by, version)
				VALUES (:orgId, :legalName, :address, :taxId, :instructions, :currency, :taxLabel, :taxPercent, :terms, :by, 1)
				ON CONFLICT (organization_id) DO UPDATE SET legal_name = :legalName, address = :address, tax_id = :taxId,
				    payment_instructions = :instructions, default_currency = :currency, default_tax_label = :taxLabel,
				    default_tax_percent = :taxPercent, payment_terms_days = :terms, updated_by = :by, updated_at = now(),
				    version = brain.billing_settings.version + 1
				""")
			.param("orgId", orgId)
			.param("legalName", s.legalName())
			.param("address", s.address())
			.param("taxId", s.taxId())
			.param("instructions", s.paymentInstructions())
			.param("currency", s.defaultCurrency())
			.param("taxLabel", s.defaultTaxLabel())
			.param("taxPercent", s.defaultTaxPercent())
			.param("terms", s.paymentTermsDays())
			.param("by", by)
			.update();
	}

	String organizationName(UUID orgId) {
		return jdbc.sql("SELECT name FROM brain.organizations WHERE id = :orgId")
			.param("orgId", orgId)
			.query(String.class)
			.optional()
			.orElse(null);
	}

	record Settings(String legalName, String address, String taxId, String paymentInstructions,
			String defaultCurrency, String defaultTaxLabel, BigDecimal defaultTaxPercent, int paymentTermsDays,
			long version) {

		static final Settings DEFAULTS = new Settings(null, null, null, null, "INR", null, null, 15, 0);

	}

	private static Settings settings(ResultSet row) throws SQLException {
		return new Settings(row.getString("legal_name"), row.getString("address"), row.getString("tax_id"),
				row.getString("payment_instructions"), row.getString("default_currency"),
				row.getString("default_tax_label"), row.getBigDecimal("default_tax_percent"),
				row.getInt("payment_terms_days"), row.getLong("version"));
	}

}
