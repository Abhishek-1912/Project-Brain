package com.projectbrain.plans;

import java.math.BigDecimal;
import java.util.Map;
import java.util.Optional;
import java.util.UUID;

import com.projectbrain.plans.PlanStore.Plan;
import com.projectbrain.plans.SubscriptionStore.Subscription;
import com.projectbrain.plans.api.PlanLimits;
import com.projectbrain.shared.web.ConflictException;
import org.springframework.stereotype.Component;

@Component
class PlanLimitsImpl implements PlanLimits {

	static final String CODE = "PLAN_LIMIT_REACHED";

	private final SubscriptionStore subscriptions;

	private final PlanStore plans;

	private final PlanUsageQueries usage;

	PlanLimitsImpl(SubscriptionStore subscriptions, PlanStore plans, PlanUsageQueries usage) {
		this.subscriptions = subscriptions;
		this.plans = plans;
		this.usage = usage;
	}

	@Override
	public void require(UUID orgId, Limit limit) {
		Optional<Subscription> subscription = subscriptions.lock(orgId);
		if (subscription.isEmpty()) {
			return;
		}
		EffectiveLimits limits = effective(subscription.get());
		Long max = switch (limit) {
			case MEMBERS -> limits.members();
			case PROJECTS -> limits.projects();
			case AGENT_RUNS -> limits.agentRunsPerMonth();
			case INTEGRATIONS -> limits.integrations();
			case CODING_RUNS -> limits.concurrentCodingRuns();
		};
		if (max == null) {
			return;
		}
		long used = usage.used(orgId, limit);
		if (used >= max) {
			throw reached(max, thing(limit), key(limit), used);
		}
	}

	@Override
	public void requireStorage(UUID orgId, long addedBytes) {
		Optional<Subscription> subscription = subscriptions.lock(orgId);
		if (subscription.isEmpty()) {
			return;
		}
		Long max = effective(subscription.get()).storageMb();
		if (max == null) {
			return;
		}
		long usedBytes = usage.storageBytes(orgId);
		if (usedBytes + addedBytes > max * PlanUsageQueries.BYTES_PER_MB) {
			long usedMb = (usedBytes + PlanUsageQueries.BYTES_PER_MB - 1) / PlanUsageQueries.BYTES_PER_MB;
			throw reached(max, "MB of documents", "storageMb", usedMb);
		}
	}

	@Override
	public Optional<BigDecimal> aiCeilingUsd(UUID orgId) {
		return subscriptions.find(orgId).map(this::effective).map(EffectiveLimits::aiMonthlyUsd);
	}

	@Override
	public Optional<Long> aiCeilingTokens(UUID orgId) {
		return subscriptions.find(orgId).map(this::effective).map(EffectiveLimits::aiMonthlyTokens);
	}

	EffectiveLimits effective(Subscription subscription) {
		Plan plan = plans.find(subscription.planKey()).orElseThrow();
		return EffectiveLimits.of(plan, subscription.overridesJson());
	}

	private static ConflictException reached(long max, String thing, String key, long used) {
		return new ConflictException("Your plan allows " + max + " " + thing + ". Ask the platform owner to change your plan.",
				CODE, Map.of("limit", key, "used", used));
	}

	private static String thing(Limit limit) {
		return switch (limit) {
			case MEMBERS -> "members";
			case PROJECTS -> "projects";
			case AGENT_RUNS -> "agent runs this month";
			case INTEGRATIONS -> "integrations";
			case CODING_RUNS -> "coding runs at once";
		};
	}

	private static String key(Limit limit) {
		return switch (limit) {
			case MEMBERS -> "members";
			case PROJECTS -> "projects";
			case AGENT_RUNS -> "agentRunsPerMonth";
			case INTEGRATIONS -> "integrations";
			case CODING_RUNS -> "concurrentCodingRuns";
		};
	}

}
