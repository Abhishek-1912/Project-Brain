package com.projectbrain;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.status;

import java.sql.Connection;
import java.sql.PreparedStatement;
import java.sql.ResultSet;
import java.sql.SQLException;
import java.util.ArrayList;
import java.util.List;
import java.util.Map;
import java.util.UUID;

import com.projectbrain.support.PlansApiTestBase;
import org.junit.jupiter.api.Test;

class PlatformIsolationTest extends PlansApiTestBase {

	private static final String NO_PRIVILEGE = "42501";

	private void everyRouteIsNotFound(UUID user, UUID someOrg) throws Exception {
		get(user, "/api/v1/platform/me").andExpect(status().isNotFound());
		get(user, "/api/v1/platform/organizations").andExpect(status().isNotFound());
		put(user, "/api/v1/platform/organizations/" + someOrg + "/subscription",
				Map.of("planKey", "TEAM", "status", "ACTIVE", "version", 0)).andExpect(status().isNotFound());
		get(user, "/api/v1/platform/plans").andExpect(status().isNotFound());
		put(user, "/api/v1/platform/plans/TEAM", Map.of("name", "Team", "active", true, "version", 0))
			.andExpect(status().isNotFound());
		get(user, "/api/v1/platform/settings").andExpect(status().isNotFound());
		put(user, "/api/v1/platform/settings",
				Map.of("organizationsOpen", true, "trialDays", 14, "maxTrialOrgsPerUser", 1, "version", 0))
			.andExpect(status().isNotFound());
		get(user, "/api/v1/platform/audit").andExpect(status().isNotFound());
	}

	@Test
	void everyRoleOfACustomerAndAStrangerGetsNotFoundOnEveryConsoleRoute() throws Exception {
		Org o = org();
		for (UUID user : new UUID[] { o.owner(), o.admin(), o.member(), o.viewer(), o.outsider() }) {
			everyRouteIsNotFound(user, o.id());
		}
		UUID client = seedClient(o, "Acme");
		UUID contact = seedPortalUser(o, client, "Asha");
		everyRouteIsNotFound(contact, o.id());
	}

	@Test
	void anOperatorGetsIn() throws Exception {
		UUID operator = seedProfile();
		seedOperator(operator);
		get(operator, "/api/v1/platform/me").andExpect(status().isOk());
	}

	@Test
	void consoleFunctionsRefuseAnyoneWhoIsNotAnOperator() throws Exception {
		Org o = org();
		List<String> calls = List.of("SELECT * FROM brain.platform_organizations(NULL, NULL)",
				"SELECT brain.platform_update_subscription('" + o.id() + "', 'TEAM', 'ACTIVE', NULL, '{}'::jsonb, NULL, 0)",
				"SELECT * FROM brain.platform_plans()",
				"SELECT brain.platform_update_plan('TEAM', 'Team', true, NULL, NULL, NULL, NULL, NULL, NULL, NULL, NULL, NULL, NULL, 0)",
				"SELECT * FROM brain.platform_settings_get()",
				"SELECT brain.platform_settings_update(true, 14, 1, 0)", "SELECT * FROM brain.platform_audit(10)");
		List<String> refused = new ArrayList<>();
		for (String sql : calls) {
			assertThatThrownBy(() -> runAs(o.owner(), o.id().toString(), sql)).as(sql)
				.isInstanceOfSatisfying(SQLException.class, ex -> assertThat(ex.getSQLState()).isEqualTo(NO_PRIVILEGE));
			refused.add(sql);
		}
		assertThat(refused).hasSameSizeAs(calls);
		// The audit and write helpers are not callable from the app at all.
		assertThatThrownBy(() -> runAs(o.owner(), "", "SELECT brain.platform_write_audit('X', NULL, '{}'::jsonb)"))
			.isInstanceOfSatisfying(SQLException.class, ex -> assertThat(ex.getSQLState()).isEqualTo(NO_PRIVILEGE));
	}

	@Test
	void theOrganizationListReturnsExactlyTheDocumentedColumns() throws Exception {
		UUID operator = seedProfile();
		seedOperator(operator);
		try (Connection app = appConnection()) {
			setContext(app, operator, "");
			try (PreparedStatement st = app.prepareStatement("SELECT * FROM brain.platform_organizations(NULL, NULL)");
					ResultSet rows = st.executeQuery()) {
				List<String> names = new ArrayList<>();
				for (int i = 1; i <= rows.getMetaData().getColumnCount(); i++) {
					names.add(rows.getMetaData().getColumnName(i));
				}
				assertThat(names).containsExactly("organization_id", "name", "slug", "created_at", "owners", "plan_key",
						"status", "trial_ends_at", "limit_overrides", "version", "members", "pending_invites", "projects",
						"agent_runs_this_month", "storage_mb", "integrations", "ai_cost_usd_this_month");
			}
		}
	}

	@Test
	void anOrganizationMemberCannotReadThePlatformAudit() throws Exception {
		Org o = org();
		get(o.owner(), "/api/v1/platform/audit").andExpect(status().isNotFound());
	}

	private static void runAs(UUID user, String org, String sql) throws SQLException {
		try (Connection app = appConnection()) {
			setContext(app, user, org);
			try (PreparedStatement st = app.prepareStatement(sql)) {
				st.execute();
			}
		}
	}

	private static void setContext(Connection app, UUID user, String org) throws SQLException {
		try (PreparedStatement st = app.prepareStatement(
				"SELECT set_config('app.current_user_id', ?, false), set_config('app.current_org_id', ?, false)")) {
			st.setString(1, user.toString());
			st.setString(2, org);
			st.execute();
		}
	}

}
