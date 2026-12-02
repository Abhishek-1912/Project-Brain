package com.projectbrain.platform;

import java.math.BigDecimal;
import java.sql.ResultSet;
import java.sql.SQLException;
import java.time.OffsetDateTime;
import java.util.List;
import java.util.UUID;

import com.projectbrain.platform.PlatformViews.AuditRow;
import com.projectbrain.platform.PlatformViews.OrganizationRow;
import com.projectbrain.platform.PlatformViews.PlanRow;
import com.projectbrain.platform.PlatformViews.SettingsView;
import com.projectbrain.platform.PlatformViews.Usage;
import com.projectbrain.shared.web.ConflictException;
import com.projectbrain.shared.web.NotFoundException;
import com.projectbrain.shared.web.UnprocessableException;
import org.springframework.jdbc.core.simple.JdbcClient;
import org.springframework.stereotype.Service;
import tools.jackson.databind.JsonNode;
import tools.jackson.databind.json.JsonMapper;

@Service
class PlatformService {

	private static final String STALE = "This was changed by someone else. Reload and try again.";

	private final PlatformTx tx;

	private final JdbcClient jdbc;

	private final JsonMapper json = JsonMapper.builder().build();

	PlatformService(PlatformTx tx, JdbcClient jdbc) {
		this.tx = tx;
		this.jdbc = jdbc;
	}

	boolean me() {
		return tx.asOperator(() -> true);
	}

	List<OrganizationRow> organizations(String status, String plan) {
		return tx.asOperator(() -> jdbc.sql("SELECT * FROM brain.platform_organizations(:status, :plan)")
			.param("status", blankToNull(status))
			.param("plan", blankToNull(plan))
			.query((rs, n) -> organization(rs))
			.list());
	}

	void updateSubscription(UUID orgId, String planKey, String status, OffsetDateTime trialEndsAt, JsonNode overrides,
			String note, long version) {
		String result = tx.asOperator(() -> jdbc
			.sql("SELECT brain.platform_update_subscription(:org, :plan, :status, :trial, CAST(:overrides AS jsonb), :note, :version)")
			.param("org", orgId)
			.param("plan", planKey)
			.param("status", status)
			.param("trial", trialEndsAt)
			.param("overrides", overrides == null ? "{}" : overrides.toString())
			.param("note", note)
			.param("version", version)
			.query(String.class)
			.single());
		check(result);
	}

	List<PlanRow> plans() {
		return tx.asOperator(() -> jdbc.sql("SELECT * FROM brain.platform_plans()")
			.query((rs, n) -> new PlanRow(rs.getString("key"), rs.getString("name"), rs.getBoolean("active"),
					rs.getBigDecimal("price_monthly"), rs.getBigDecimal("price_yearly"), integer(rs, "members"),
					integer(rs, "projects"), rs.getBigDecimal("ai_monthly_usd"), longValue(rs, "ai_monthly_tokens"),
					integer(rs, "agent_runs_per_month"), integer(rs, "storage_mb"), integer(rs, "integrations"),
					integer(rs, "concurrent_coding_runs"), rs.getLong("version")))
			.list());
	}

	void updatePlan(String key, PlanRow plan, long version) {
		String result = tx.asOperator(() -> jdbc.sql("""
				SELECT brain.platform_update_plan(:key, :name, :active, :monthly, :yearly, :members, :projects, :usd,
				    :tokens, :runs, :storage, :integrations, :coding, :version)
				""")
			.param("key", key)
			.param("name", plan.name())
			.param("active", plan.active())
			.param("monthly", plan.priceMonthly())
			.param("yearly", plan.priceYearly())
			.param("members", plan.members())
			.param("projects", plan.projects())
			.param("usd", plan.aiMonthlyUsd())
			.param("tokens", plan.aiMonthlyTokens())
			.param("runs", plan.agentRunsPerMonth())
			.param("storage", plan.storageMb())
			.param("integrations", plan.integrations())
			.param("coding", plan.concurrentCodingRuns())
			.param("version", version)
			.query(String.class)
			.single());
		check(result);
	}

	SettingsView settings() {
		return tx.asOperator(() -> jdbc.sql("SELECT * FROM brain.platform_settings_get()")
			.query((rs, n) -> new SettingsView(rs.getBoolean("organizations_open"), rs.getInt("trial_days"),
					rs.getInt("max_trial_orgs_per_user"), rs.getLong("version")))
			.single());
	}

	void updateSettings(boolean open, int trialDays, int maxTrials, long version) {
		String result = tx.asOperator(() -> jdbc.sql("SELECT brain.platform_settings_update(:open, :days, :max, :version)")
			.param("open", open)
			.param("days", trialDays)
			.param("max", maxTrials)
			.param("version", version)
			.query(String.class)
			.single());
		check(result);
	}

	List<AuditRow> audit(int limit) {
		return tx.asOperator(() -> jdbc.sql("SELECT * FROM brain.platform_audit(:limit)")
			.param("limit", limit)
			.query((rs, n) -> new AuditRow(rs.getObject("id", UUID.class), rs.getObject("actor_id", UUID.class),
					rs.getString("actor_email"), rs.getString("action"),
					rs.getObject("target_organization_id", UUID.class), parse(rs.getString("metadata")),
					rs.getObject("created_at", OffsetDateTime.class)))
			.list());
	}

	private OrganizationRow organization(ResultSet rs) throws SQLException {
		Usage usage = new Usage(rs.getInt("members"), rs.getInt("pending_invites"), rs.getInt("projects"),
				rs.getInt("agent_runs_this_month"),
				rs.getBigDecimal("storage_mb").setScale(1, java.math.RoundingMode.HALF_UP), rs.getInt("integrations"),
				rs.getBigDecimal("ai_cost_usd_this_month"));
		return new OrganizationRow(rs.getObject("organization_id", UUID.class), rs.getString("name"),
				rs.getString("slug"), rs.getObject("created_at", OffsetDateTime.class), parse(rs.getString("owners")),
				rs.getString("plan_key"), rs.getString("status"), rs.getObject("trial_ends_at", OffsetDateTime.class),
				parse(rs.getString("limit_overrides")), rs.getLong("version"), usage);
	}

	private JsonNode parse(String text) {
		return json.readTree(text);
	}

	private static Integer integer(ResultSet rs, String column) throws SQLException {
		int v = rs.getInt(column);
		return rs.wasNull() ? null : v;
	}

	private static Long longValue(ResultSet rs, String column) throws SQLException {
		long v = rs.getLong(column);
		return rs.wasNull() ? null : v;
	}

	private static String blankToNull(String s) {
		return s == null || s.isBlank() ? null : s.strip();
	}

	private static void check(String result) {
		switch (result) {
			case "OK" -> {
			}
			case "NOT_FOUND" -> throw new NotFoundException("Not found.");
			case "STALE" -> throw new ConflictException(STALE);
			case "INVALID_PLAN" -> throw new UnprocessableException("That plan does not exist.");
			case "INVALID_STATUS" -> throw new UnprocessableException("Choose TRIAL, ACTIVE, SUSPENDED or CANCELLED.");
			case "INVALID_OVERRIDES" -> throw new UnprocessableException(
					"Overrides must be numbers of 0 or more, or null for unlimited, on known limits.");
			default -> throw new UnprocessableException("Those values are not allowed.");
		}
	}

}
