package com.projectbrain.support;

import java.sql.SQLException;
import java.util.UUID;

/** Seeds subscriptions, operators and overrides past row-level security for the Phase 10 tests. */
public abstract class PlansApiTestBase extends CommercialApiTestBase {

	/** Gives the organization a subscription row. The trial end is an ISO instant, or null. */
	protected static void seedSubscription(Org o, String planKey, String status, String trialEndsAtIsoOrNull)
			throws SQLException {
		execute("INSERT INTO brain.organization_subscriptions (organization_id, plan_key, status, trial_ends_at) "
				+ "VALUES (?, ?, ?, CAST(? AS timestamptz)) ON CONFLICT (organization_id) DO UPDATE SET plan_key = ?, "
				+ "status = ?, trial_ends_at = CAST(? AS timestamptz)", o.id(), planKey, status, trialEndsAtIsoOrNull,
				planKey, status, trialEndsAtIsoOrNull);
	}

	protected static void seedOperator(UUID user) throws SQLException {
		execute("INSERT INTO brain.platform_operators (user_id, note) VALUES (?, 'test operator') ON CONFLICT DO NOTHING",
				user);
	}

	/** Replaces the organization's limit overrides, for example {@code {"projects": 2, "members": null}}. */
	protected static void setOverrides(Org o, String json) throws SQLException {
		execute("UPDATE brain.organization_subscriptions SET limit_overrides = CAST(? AS jsonb) WHERE organization_id = ?",
				json, o.id());
	}

	/** An uploaded requirement document of the given size in bytes. */
	protected static void seedDocument(Org o, UUID project, int sizeBytes) throws SQLException {
		execute("INSERT INTO brain.requirement_documents (id, organization_id, project_id, name, media_type, size_bytes, "
				+ "sha256, extracted_text, dummy_data_confirmed, uploaded_by) "
				+ "VALUES (?, ?, ?, 'dummy.md', 'text/markdown', ?, ?, 'Dummy', true, ?)", UUID.randomUUID(), o.id(),
				project, sizeBytes, UUID.randomUUID().toString().replace("-", "").repeat(2), o.owner());
	}

}
