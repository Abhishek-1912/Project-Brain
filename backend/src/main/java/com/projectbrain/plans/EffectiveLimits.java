package com.projectbrain.plans;

import java.math.BigDecimal;

import com.projectbrain.plans.PlanStore.Plan;
import tools.jackson.databind.JsonNode;
import tools.jackson.databind.json.JsonMapper;

/**
 * An organization's limits: the plan's values with the organization's overrides on top. In the overrides a key that is
 * present wins, and a present key with null means unlimited. Null in a field means unlimited.
 */
record EffectiveLimits(Long members, Long projects, BigDecimal aiMonthlyUsd, Long aiMonthlyTokens,
		Long agentRunsPerMonth, Long storageMb, Long integrations, Long concurrentCodingRuns) {

	private static final JsonMapper JSON = JsonMapper.builder().build();

	static EffectiveLimits of(Plan plan, String overridesJson) {
		JsonNode o = overridesJson == null ? JSON.createObjectNode() : JSON.readTree(overridesJson);
		return new EffectiveLimits(whole(o, "members", plan.members()), whole(o, "projects", plan.projects()),
				money(o, "aiMonthlyUsd", plan.aiMonthlyUsd()), whole(o, "aiMonthlyTokens", plan.aiMonthlyTokens()),
				whole(o, "agentRunsPerMonth", plan.agentRunsPerMonth()), whole(o, "storageMb", plan.storageMb()),
				whole(o, "integrations", plan.integrations()),
				whole(o, "concurrentCodingRuns", plan.concurrentCodingRuns()));
	}

	/** The limits of an organization that has no subscription: all unlimited. */
	static EffectiveLimits unlimited() {
		return new EffectiveLimits(null, null, null, null, null, null, null, null);
	}

	private static Long whole(JsonNode overrides, String key, Number planValue) {
		if (overrides.has(key)) {
			JsonNode v = overrides.get(key);
			return v.isNull() ? null : v.asLong();
		}
		return planValue == null ? null : planValue.longValue();
	}

	private static BigDecimal money(JsonNode overrides, String key, BigDecimal planValue) {
		if (overrides.has(key)) {
			JsonNode v = overrides.get(key);
			return v.isNull() ? null : v.decimalValue();
		}
		return planValue;
	}

}
