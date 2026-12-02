package com.projectbrain.plans;

import java.time.OffsetDateTime;
import java.util.Optional;
import java.util.UUID;

import org.springframework.jdbc.core.simple.JdbcClient;
import org.springframework.stereotype.Component;

/** Subscriptions. Every method must run inside an organization transaction. */
@Component
class SubscriptionStore {

	private static final String SELECT = """
			SELECT organization_id, plan_key, status, trial_ends_at, limit_overrides::text AS overrides, version
			FROM brain.organization_subscriptions WHERE organization_id = :orgId
			""";

	private final JdbcClient jdbc;

	SubscriptionStore(JdbcClient jdbc) {
		this.jdbc = jdbc;
	}

	Optional<Subscription> find(UUID orgId) {
		return jdbc.sql(SELECT).param("orgId", orgId).query((row, n) -> subscription(row)).optional();
	}

	/** Locks the row until the transaction ends, so concurrent limit checks for one organization take turns. */
	Optional<Subscription> lock(UUID orgId) {
		return jdbc.sql(SELECT + " FOR UPDATE").param("orgId", orgId).query((row, n) -> subscription(row)).optional();
	}

	record Subscription(UUID organizationId, String planKey, String status, OffsetDateTime trialEndsAt,
			String overridesJson, long version) {
	}

	private static Subscription subscription(java.sql.ResultSet row) throws java.sql.SQLException {
		return new Subscription(row.getObject("organization_id", UUID.class), row.getString("plan_key"),
				row.getString("status"), row.getObject("trial_ends_at", OffsetDateTime.class), row.getString("overrides"),
				row.getLong("version"));
	}

}
