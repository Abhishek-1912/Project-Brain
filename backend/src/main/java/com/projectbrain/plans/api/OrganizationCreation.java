package com.projectbrain.plans.api;

import java.util.UUID;

/** Platform rules for creating a new organization. */
public interface OrganizationCreation {

	/**
	 * Refuses when new organizations are closed or the person already has their trial organization. Platform
	 * operators are exempt from both. Call it before the organization is created, outside an organization transaction.
	 */
	void requireAllowed(UUID userId);

}
