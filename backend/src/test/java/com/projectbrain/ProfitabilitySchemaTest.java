package com.projectbrain;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;

import java.sql.Connection;
import java.sql.PreparedStatement;
import java.sql.ResultSet;
import java.sql.SQLException;
import java.util.List;
import java.util.UUID;

import com.projectbrain.support.TeamApiTestBase;
import org.junit.jupiter.api.Test;

/** Phase 9 part C schema. Tenant and portal cases connect as brain_app, so row-level security and grants apply. */
class ProfitabilitySchemaTest extends TeamApiTestBase {

	private static final String CHECK_VIOLATION = "23514";

	private static final List<String> NEW_TABLES = List.of("cost_entries", "project_estimates", "profitability_settings");

	private record Fixture(UUID owner, UUID org, UUID project) {
	}

	private static Fixture fixture() throws SQLException {
		UUID owner = seedProfile();
		UUID org = seedOrg(owner);
		return new Fixture(owner, org, seedProject(org, owner, "ACTIVE"));
	}

	private static void seedAll(Fixture f) throws SQLException {
		execute("INSERT INTO brain.cost_entries (id, organization_id, project_id, incurred_on, kind, note, amount, created_by) "
				+ "VALUES (?, ?, ?, current_date, 'INFRASTRUCTURE', 'Hosting', 500, ?)", UUID.randomUUID(), f.org, f.project,
				f.owner);
		execute("INSERT INTO brain.project_estimates (organization_id, project_id, developer) VALUES (?, ?, 1000)", f.org,
				f.project);
		execute("INSERT INTO brain.profitability_settings (organization_id, usd_to_inr_rate) VALUES (?, 83.5)", f.org);
	}

	@Test
	void newTablesForceRowLevelSecurity() throws Exception {
		assertThat(countRows("""
				SELECT count(*) FROM pg_class c JOIN pg_namespace n ON n.oid = c.relnamespace
				WHERE n.nspname = 'brain' AND c.relrowsecurity AND c.relforcerowsecurity AND c.relname = ANY (?)
				""", (Object) NEW_TABLES.toArray(String[]::new))).isEqualTo(NEW_TABLES.size());
	}

	@Test
	void everyNewTableHidesOtherOrganizations() throws Exception {
		UUID owner = seedProfile();
		UUID org = seedOrg(owner);
		Fixture other = fixture();
		seedAll(other);
		for (String table : NEW_TABLES) {
			String sql = "SELECT count(*) FROM brain." + table + " WHERE organization_id = '" + other.org + "'";
			assertThat(countAs(owner, org.toString(), "", sql)).as(table).isZero();
			assertThat(countAs(other.owner, other.org.toString(), "", sql)).as(table).isPositive();
		}
	}

	@Test
	void aPortalContextSeesNothing() throws Exception {
		Fixture f = fixture();
		seedAll(f);
		UUID portalUser = seedProfile();
		for (String table : NEW_TABLES) {
			assertThat(countAs(portalUser, "", UUID.randomUUID().toString(), "SELECT count(*) FROM brain." + table))
				.as(table)
				.isZero();
		}
	}

	@Test
	void hoursAndRateGoTogetherAndOnlyForDeveloperTime() throws Exception {
		Fixture f = fixture();
		assertCheckViolation(f, "'DEVELOPER', 100, 2, NULL");
		assertCheckViolation(f, "'DEVELOPER', 100, NULL, 800");
		assertCheckViolation(f, "'INFRASTRUCTURE', 100, 2, 800");
		assertCheckViolation(f, "'OTHER', 0, NULL, NULL");
		execute("INSERT INTO brain.cost_entries (id, organization_id, project_id, incurred_on, kind, note, hours, hourly_rate, "
				+ "amount, created_by) VALUES (?, ?, ?, current_date, 'DEVELOPER', 'Build', 2, 800, 1600, ?)",
				UUID.randomUUID(), f.org, f.project, f.owner);
	}

	@Test
	void theExchangeRateIsAboveZeroAndAtMostTenThousand() throws Exception {
		Fixture f = fixture();
		for (String rate : List.of("0", "10001")) {
			assertThatThrownBy(() -> execute("INSERT INTO brain.profitability_settings (organization_id, usd_to_inr_rate) "
					+ "VALUES (?, " + rate + ")", f.org))
				.isInstanceOfSatisfying(SQLException.class, ex -> assertThat(ex.getSQLState()).isEqualTo(CHECK_VIOLATION));
		}
	}

	private static void assertCheckViolation(Fixture f, String kindAmountHoursRate) {
		assertThatThrownBy(() -> execute("INSERT INTO brain.cost_entries (id, organization_id, project_id, incurred_on, kind, "
				+ "note, amount, hours, hourly_rate, created_by) SELECT ?, ?, ?, current_date, v.k, 'Note', v.a::numeric, v.h::numeric, v.r::numeric, ? "
				+ "FROM (VALUES (" + kindAmountHoursRate + ")) AS v(k, a, h, r)", UUID.randomUUID(), f.org, f.project, f.owner))
			.isInstanceOfSatisfying(SQLException.class, ex -> assertThat(ex.getSQLState()).isEqualTo(CHECK_VIOLATION));
	}

	private static long countAs(UUID user, String org, String client, String sql) throws SQLException {
		try (Connection app = appConnection()) {
			try (PreparedStatement statement = app.prepareStatement("SELECT set_config('app.current_user_id', ?, false), "
					+ "set_config('app.current_org_id', ?, false), set_config('app.current_client_id', ?, false)")) {
				statement.setString(1, user.toString());
				statement.setString(2, org);
				statement.setString(3, client);
				statement.execute();
			}
			try (PreparedStatement statement = app.prepareStatement(sql); ResultSet rows = statement.executeQuery()) {
				rows.next();
				return rows.getLong(1);
			}
		}
	}

}
