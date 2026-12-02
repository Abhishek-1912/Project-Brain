package com.projectbrain.plans.api;

import java.math.BigDecimal;
import java.util.Optional;
import java.util.UUID;

/**
 * The plan limits of an organization. Every method must run inside an organization transaction. An organization with
 * no subscription, or with an unlimited limit, is never refused.
 */
public interface PlanLimits {

	/**
	 * Refuses with a 409 {@code PLAN_LIMIT_REACHED} when current usage is already at the limit, so it is called before
	 * one more of the thing is created. It locks the organization's subscription row first, so two requests at once
	 * cannot both take the last slot.
	 */
	void require(UUID orgId, Limit limit);

	/** Refuses when the documents already uploaded plus {@code addedBytes} would go over the storage limit. */
	void requireStorage(UUID orgId, long addedBytes);

	/** The most the AI budget may be in US dollars, empty when the plan has no ceiling. */
	Optional<BigDecimal> aiCeilingUsd(UUID orgId);

	/** The most the AI budget may be in tokens, empty when the plan has no ceiling. */
	Optional<Long> aiCeilingTokens(UUID orgId);

	enum Limit {
		MEMBERS, PROJECTS, AGENT_RUNS, INTEGRATIONS, CODING_RUNS
	}

}
