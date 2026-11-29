package com.projectbrain.agent.api;

import java.util.UUID;

/** The organization's monthly AI budget. Every method must run inside an organization transaction. */
public interface SpendGuard {

	/** Throws a conflict when this month's cost or tokens have reached the budget. */
	void requireAvailable(UUID orgId);

	long tokensLeft(UUID orgId);

}
