package com.projectbrain.plans;

import java.math.BigDecimal;
import java.time.OffsetDateTime;
import java.util.ArrayList;
import java.util.List;
import java.util.UUID;

import com.projectbrain.organization.api.OrgTx;
import com.projectbrain.organization.api.Permission;
import com.projectbrain.plans.PlanStore.Plan;
import com.projectbrain.plans.SubscriptionStore.Subscription;
import com.projectbrain.plans.api.OrganizationAccess;
import org.springframework.stereotype.Service;

/** The plan and usage of one organization, for its members. */
@Service
class SubscriptionService {

	private final SubscriptionStore subscriptions;

	private final PlanStore plans;

	private final PlanUsageQueries usage;

	private final OrganizationAccess access;

	private final OrgTx orgTx;

	SubscriptionService(SubscriptionStore subscriptions, PlanStore plans, PlanUsageQueries usage, OrganizationAccess access,
			OrgTx orgTx) {
		this.subscriptions = subscriptions;
		this.plans = plans;
		this.usage = usage;
		this.access = access;
		this.orgTx = orgTx;
	}

	SubscriptionView view(UUID orgId) {
		return orgTx.inOrg(orgId, Permission.VIEW, () -> {
			boolean readOnly = !access.writable(orgId);
			var found = subscriptions.find(orgId);
			Subscription subscription = found.orElse(null);
			Plan plan = plans.find(subscription == null ? "INTERNAL" : subscription.planKey()).orElseThrow();
			EffectiveLimits limits = subscription == null ? EffectiveLimits.unlimited()
					: EffectiveLimits.of(plan, subscription.overridesJson());
			String status = subscription == null ? "ACTIVE" : subscription.status();
			OffsetDateTime trialEnds = subscription == null ? null : subscription.trialEndsAt();
			boolean trialEnded = "TRIAL".equals(status) && trialEnds != null && trialEnds.isBefore(OffsetDateTime.now());
			List<LimitView> rows = new ArrayList<>();
			rows.add(new LimitView("members", "Members", limits.members(), usage.members(orgId)));
			rows.add(new LimitView("projects", "Projects", limits.projects(), usage.projects(orgId)));
			rows.add(new LimitView("agentRunsPerMonth", "Agent runs this month", limits.agentRunsPerMonth(),
					usage.agentRunsThisMonth(orgId)));
			rows.add(new LimitView("storageMb", "Document storage (MB)", limits.storageMb(),
					(usage.storageBytes(orgId) + PlanUsageQueries.BYTES_PER_MB - 1) / PlanUsageQueries.BYTES_PER_MB));
			rows.add(new LimitView("integrations", "Integrations", limits.integrations(), usage.integrations(orgId)));
			rows.add(new LimitView("concurrentCodingRuns", "Coding runs at once", limits.concurrentCodingRuns(),
					usage.codingRunsAtOnce(orgId)));
			// AI use is on the usage page, so these two show the ceiling only.
			rows.add(new LimitView("aiMonthlyUsd", "AI budget per month (US dollars)", money(limits.aiMonthlyUsd()), null));
			rows.add(new LimitView("aiMonthlyTokens", "AI tokens per month", limits.aiMonthlyTokens(), null));
			return new SubscriptionView(plan.key(), plan.name(), status, trialEnded ? "TRIAL_ENDED" : status, trialEnds,
					readOnly, rows);
		});
	}

	private static String money(BigDecimal value) {
		return value == null ? null : value.setScale(2, java.math.RoundingMode.HALF_UP).toPlainString();
	}

	/** {@code max} is a number, a string for dollars, or null when unlimited. {@code used} is null when not counted here. */
	record LimitView(String limit, String label, Object max, Long used) {
	}

	record SubscriptionView(String planKey, String planName, String status, String effectiveStatus,
			OffsetDateTime trialEndsAt, boolean readOnly, List<LimitView> limits) {
	}

}
