package com.projectbrain.agent;

import java.math.BigDecimal;
import java.util.List;
import java.util.Map;
import java.util.UUID;

import com.projectbrain.agent.UsageQueries.AgentSpend;
import com.projectbrain.agent.UsageQueries.ProjectSpend;
import com.projectbrain.agent.UsageQueries.RecentRun;
import com.projectbrain.agent.UsageQueries.Spend;
import com.projectbrain.agent.api.SpendGuard;
import com.projectbrain.audit.api.AuditLog;
import com.projectbrain.identity.api.CurrentUserProvider;
import com.projectbrain.organization.api.OrgTx;
import com.projectbrain.organization.api.Permission;
import com.projectbrain.plans.api.PlanLimits;
import com.projectbrain.shared.web.ConflictException;
import com.projectbrain.shared.web.UnprocessableException;
import org.springframework.jdbc.core.simple.JdbcClient;
import org.springframework.stereotype.Service;

/**
 * The monthly budget is checked before an AI feature starts. A run already going finishes, bounded by its own limits.
 */
@Service
class BudgetService implements SpendGuard {

	private static final String USED_UP = "The monthly AI budget is used up. The Owner can raise it on the Usage page.";

	/** Matches the column defaults, for an organization that has not changed its budget. */
	private static final Budget DEFAULT = new Budget(new BigDecimal("5.00"), 2_000_000, 80);

	private final OrgTx orgTx;

	private final JdbcClient jdbc;

	private final UsageQueries usage;

	private final CurrentUserProvider currentUser;

	private final AuditLog auditLog;

	private final PlanLimits planLimits;

	BudgetService(OrgTx orgTx, JdbcClient jdbc, UsageQueries usage, CurrentUserProvider currentUser,
			AuditLog auditLog, PlanLimits planLimits) {
		this.planLimits = planLimits;
		this.orgTx = orgTx;
		this.jdbc = jdbc;
		this.usage = usage;
		this.currentUser = currentUser;
		this.auditLog = auditLog;
	}

	@Override
	public void requireAvailable(UUID orgId) {
		if (budget(orgId).reachedBy(usage.month(orgId), 100)) {
			throw new ConflictException(USED_UP);
		}
	}

	@Override
	public long tokensLeft(UUID orgId) {
		return Math.max(0, budget(orgId).monthlyTokenLimit() - usage.month(orgId).tokens());
	}

	UsageReport report(UUID orgId) {
		// Owners and Admins, who also hold the audit permission.
		return orgTx.inOrg(orgId, Permission.VIEW_AUDIT, () -> {
			Budget budget = budget(orgId);
			Spend month = usage.month(orgId);
			return new UsageReport(month, budget, budget.reachedBy(month, budget.warnPercent()),
					budget.reachedBy(month, 100), usage.byProject(orgId), usage.byAgent(orgId),
					usage.recentRuns(orgId));
		});
	}

	Budget update(UUID orgId, Budget budget) {
		UUID actor = currentUser.get().id();
		// Only the Owner may edit the organization.
		return orgTx.inOrg(orgId, Permission.EDIT_ORGANIZATION, () -> {
			requireWithinCeiling(orgId, budget);
			// Creating the row first lets the lock below cover two first-time changes at once.
			jdbc.sql("INSERT INTO brain.organization_budgets (organization_id) VALUES (:orgId) ON CONFLICT DO NOTHING")
				.param("orgId", orgId)
				.update();
			jdbc.sql("SELECT 1 FROM brain.organization_budgets WHERE organization_id = :orgId FOR UPDATE")
				.param("orgId", orgId)
				.query(Integer.class)
				.single();
			Budget old = saved(orgId);
			jdbc.sql("""
					UPDATE brain.organization_budgets
					SET monthly_limit_usd = :usd, monthly_token_limit = :tokens, warn_percent = :warn,
					    updated_by = :actor, updated_at = now()
					WHERE organization_id = :orgId
					""")
				.param("usd", budget.monthlyLimitUsd())
				.param("tokens", budget.monthlyTokenLimit())
				.param("warn", budget.warnPercent())
				.param("actor", actor)
				.param("orgId", orgId)
				.update();
			Budget saved = saved(orgId);
			auditLog.record(orgId, "BUDGET_UPDATED", "BUDGET", orgId,
					Map.of("old", old.metadata(), "new", saved.metadata()));
			return budget(orgId);
		});
	}

	/** What counts: the saved setting, held down to the plan's ceiling. The saved setting itself is never rewritten. */
	private Budget budget(UUID orgId) {
		Budget saved = saved(orgId);
		BigDecimal usd = planLimits.aiCeilingUsd(orgId).map(c -> c.min(saved.monthlyLimitUsd())).orElse(saved.monthlyLimitUsd());
		long tokens = planLimits.aiCeilingTokens(orgId).map(c -> Math.min(c, saved.monthlyTokenLimit()))
			.orElse(saved.monthlyTokenLimit());
		return new Budget(usd, tokens, saved.warnPercent());
	}

	private void requireWithinCeiling(UUID orgId, Budget wanted) {
		planLimits.aiCeilingUsd(orgId).ifPresent(ceiling -> {
			if (wanted.monthlyLimitUsd().compareTo(ceiling) > 0) {
				throw new UnprocessableException("Your plan allows an AI budget of up to $"
						+ ceiling.setScale(2, java.math.RoundingMode.HALF_UP).toPlainString() + ".");
			}
		});
		planLimits.aiCeilingTokens(orgId).ifPresent(ceiling -> {
			if (wanted.monthlyTokenLimit() > ceiling) {
				throw new UnprocessableException("Your plan allows an AI budget of up to "
						+ String.format(java.util.Locale.ROOT, "%,d", ceiling) + " tokens.");
			}
		});
	}

	private Budget saved(UUID orgId) {
		return jdbc.sql("""
				SELECT monthly_limit_usd, monthly_token_limit, warn_percent FROM brain.organization_budgets
				WHERE organization_id = :orgId
				""")
			.param("orgId", orgId)
			.query((row, rowNumber) -> new Budget(row.getBigDecimal("monthly_limit_usd"),
					row.getLong("monthly_token_limit"), row.getInt("warn_percent")))
			.optional()
			.orElse(DEFAULT);
	}

	record Budget(BigDecimal monthlyLimitUsd, long monthlyTokenLimit, int warnPercent) {

		/** True when cost or tokens have reached this percent of their limit. */
		boolean reachedBy(Spend spend, int percent) {
			BigDecimal share = BigDecimal.valueOf(percent).movePointLeft(2);
			return spend.costUsd().compareTo(monthlyLimitUsd.multiply(share)) >= 0 || BigDecimal.valueOf(spend.tokens())
				.compareTo(BigDecimal.valueOf(monthlyTokenLimit).multiply(share)) >= 0;
		}

		Map<String, Object> metadata() {
			return Map.of("monthlyLimitUsd", monthlyLimitUsd, "monthlyTokenLimit", monthlyTokenLimit, "warnPercent",
					warnPercent);
		}

	}

	record UsageReport(Spend month, Budget budget, boolean warning, boolean blocked, List<ProjectSpend> byProject,
			List<AgentSpend> byAgent, List<RecentRun> recentRuns) {
	}

}
