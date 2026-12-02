package com.projectbrain.plans.api;

import java.util.UUID;

/** Whether an organization may be changed. It is read-only when its plan is not active. */
public interface OrganizationAccess {

	/** True when the organization has no subscription, is ACTIVE, or is on a trial that has not ended. */
	boolean writable(UUID orgId);

	/** Throws a 403 {@code ORGANIZATION_READ_ONLY} when the organization is not writable. */
	void requireWritable(UUID orgId);

	/**
	 * For a portal write, inside a portal transaction: throws a 403 {@code ORGANIZATION_READ_ONLY} with the portal
	 * message when the client's organization is read-only.
	 */
	void requirePortalWritable();

}
