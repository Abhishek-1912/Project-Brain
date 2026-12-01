package com.projectbrain.delivery.api;

import java.util.UUID;

/** The rule that a QA run may change tests only, applied to the commits on the task's pull request. */
public interface QaChanges {

	/**
	 * Before testing passes: checks any QA commits that were not checked when their run ended. Throws ConflictException
	 * when they cannot be checked, or when they changed more than tests, after failing the testing round. Manages its own
	 * transactions; the current user must already be allowed to sign testing off.
	 */
	void requireCleared(UUID orgId, UUID taskId);

}
