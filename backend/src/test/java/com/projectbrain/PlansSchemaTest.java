package com.projectbrain;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;

import java.sql.Connection;
import java.sql.PreparedStatement;
import java.sql.ResultSet;
import java.sql.SQLException;
import java.util.UUID;

import com.projectbrain.support.PlansApiTestBase;
import org.junit.jupiter.api.Test;

/** Phase 10 schema. App cases connect as brain_app, so row-level security and grants apply. */
class PlansSchemaTest extends PlansApiTestBase {

	private static final String CHECK_VIOLATION = "23514";

	private static final String NO_PRIVILEGE = "42501";

	private static Org seeded() throws SQLException {
		return org();
	}

	@Test
	void subscriptionsForceRowLevelSecurityAndHideOtherOrganizations() throws Exception {
		assertThat(countRows("""
				SELECT count(*) FROM pg_class c JOIN pg_namespace n ON n.oid = c.relnamespace
				WHERE n.nspname = 'brain' AND c.relrowsecurity AND c.relforcerowsecurity
				  AND c.relname = 'organization_subscriptions'
				""")).isEqualTo(1);
		Org mine = seeded();
		Org other = seeded();
		seedSubscription(other, "STARTER", "TRIAL", "2099-01-01T00:00:00Z");
		String sql = "SELECT count(*) FROM brain.organization_subscriptions WHERE organization_id = '" + other.id() + "'";
		assertThat(countAs(mine.owner(), mine.id().toString(), "", sql)).isZero();
		assertThat(countAs(other.owner(), other.id().toString(), "", sql)).isEqualTo(1);
	}

	@Test
	void aPortalContextSeesNoSubscriptions() throws Exception {
		Org o = seeded();
		seedSubscription(o, "STARTER", "TRIAL", "2099-01-01T00:00:00Z");
		assertThat(countAs(seedProfile(), "", UUID.randomUUID().toString(), "SELECT count(*) FROM brain.organization_subscriptions"))
			.isZero();
	}

	@Test
	void theAppCanReadPlansButNotChangeThem() throws Exception {
		Org o = seeded();
		assertThat(countAs(o.owner(), o.id().toString(), "", "SELECT count(*) FROM brain.plans")).isEqualTo(5);
		assertThat(countAs(o.owner(), o.id().toString(), "",
				"SELECT count(*) FROM brain.plans WHERE key = 'STARTER' AND members = 3 AND projects = 3 "
						+ "AND ai_monthly_usd = 5.00 AND ai_monthly_tokens = 2000000 AND agent_runs_per_month = 50 "
						+ "AND storage_mb = 500 AND integrations = 1 AND concurrent_coding_runs = 1 AND price_monthly = 999"))
			.isEqualTo(1);
		assertThat(countAs(o.owner(), o.id().toString(), "",
				"SELECT count(*) FROM brain.plans WHERE key IN ('INTERNAL', 'ENTERPRISE') AND members IS NULL "
						+ "AND projects IS NULL AND storage_mb IS NULL")).isEqualTo(2);
		for (String sql : new String[] { "INSERT INTO brain.plans (key, name, active) VALUES ('X', 'X', true)",
				"UPDATE brain.plans SET members = 99", "DELETE FROM brain.plans" }) {
			assertThatThrownBy(() -> countAs(o.owner(), o.id().toString(), "", sql))
				.isInstanceOfSatisfying(SQLException.class, ex -> assertThat(ex.getSQLState()).isEqualTo(NO_PRIVILEGE));
		}
	}

	@Test
	void theAppCannotReadThePlatformTables() throws Exception {
		Org o = seeded();
		for (String table : new String[] { "platform_operators", "platform_settings", "platform_audit_events" }) {
			assertThatThrownBy(() -> countAs(o.owner(), o.id().toString(), "", "SELECT count(*) FROM brain." + table))
				.as(table)
				.isInstanceOfSatisfying(SQLException.class, ex -> assertThat(ex.getSQLState()).isEqualTo(NO_PRIVILEGE));
		}
	}

	@Test
	void aStatusOutsideTheFourIsRefused() throws Exception {
		Org o = seeded();
		assertThatThrownBy(() -> seedSubscription(o, "STARTER", "PAUSED", null))
			.isInstanceOfSatisfying(SQLException.class, ex -> assertThat(ex.getSQLState()).isEqualTo(CHECK_VIOLATION));
	}

	@Test
	void anOrganizationIsWritableOnlyWhileItsPlanIsActive() throws Exception {
		Org none = seeded();
		assertThat(writable(none)).as("no row").isTrue();
		Org active = seeded();
		seedSubscription(active, "TEAM", "ACTIVE", null);
		assertThat(writable(active)).isTrue();
		Org trial = seeded();
		seedSubscription(trial, "STARTER", "TRIAL", java.time.Instant.now().plus(java.time.Duration.ofDays(1)).toString());
		assertThat(writable(trial)).as("trial ends tomorrow").isTrue();
		Org ended = seeded();
		seedSubscription(ended, "STARTER", "TRIAL", java.time.Instant.now().minus(java.time.Duration.ofDays(1)).toString());
		assertThat(writable(ended)).as("trial ended yesterday").isFalse();
		Org suspended = seeded();
		seedSubscription(suspended, "TEAM", "SUSPENDED", null);
		assertThat(writable(suspended)).isFalse();
		Org cancelled = seeded();
		seedSubscription(cancelled, "TEAM", "CANCELLED", null);
		assertThat(writable(cancelled)).isFalse();
	}

	@Test
	void onlyAnOperatorIsAnOperatorAndSettingsArePublic() throws Exception {
		Org o = seeded();
		assertThat(scalarAs(o.owner(), "SELECT brain.platform_is_operator()")).isEqualTo("false");
		seedOperator(o.owner());
		assertThat(scalarAs(o.owner(), "SELECT brain.platform_is_operator()")).isEqualTo("true");
		assertThat(scalarAs(o.member(), "SELECT organizations_open || ',' || trial_days || ',' || max_trial_orgs_per_user "
				+ "FROM brain.platform_public_settings()")).isEqualTo("true,14,1");
	}

	private static boolean writable(Org o) throws SQLException {
		return Boolean.parseBoolean(scalarAs(o.owner(), "SELECT brain.organization_writable('" + o.id() + "')"));
	}

	private static String scalarAs(UUID user, String sql) throws SQLException {
		try (Connection app = appConnection()) {
			setContext(app, user, "", "");
			try (PreparedStatement statement = app.prepareStatement(sql); ResultSet rows = statement.executeQuery()) {
				rows.next();
				return String.valueOf(rows.getObject(1));
			}
		}
	}

	private static long countAs(UUID user, String org, String client, String sql) throws SQLException {
		try (Connection app = appConnection()) {
			setContext(app, user, org, client);
			try (PreparedStatement statement = app.prepareStatement(sql); ResultSet rows = statement.executeQuery()) {
				rows.next();
				return rows.getLong(1);
			}
		}
	}

	private static void setContext(Connection app, UUID user, String org, String client) throws SQLException {
		try (PreparedStatement statement = app.prepareStatement("SELECT set_config('app.current_user_id', ?, false), "
				+ "set_config('app.current_org_id', ?, false), set_config('app.current_client_id', ?, false)")) {
			statement.setString(1, user.toString());
			statement.setString(2, org);
			statement.setString(3, client);
			statement.execute();
		}
	}

}
