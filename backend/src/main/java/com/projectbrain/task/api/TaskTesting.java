package com.projectbrain.task.api;

import java.util.Optional;
import java.util.UUID;

/** How testing sign-off moves a task. Every method must run inside an organization transaction. */
public interface TaskTesting {

	/** The task's project, status and job role, or empty when the task does not exist in the organization. */
	Optional<TestingTask> find(UUID orgId, UUID taskId);

	/** Locks the task. In testing to In review, recorded as TESTING_PASSED. Throws 409 when it is not in testing. */
	void testingPassed(UUID orgId, UUID taskId, UUID actor);

	/**
	 * Locks the task. In testing to In progress, recorded as TESTING_FAILED with the feedback as its comment, which the
	 * next developer run receives like a rejection comment. Throws 409 when it is not in testing.
	 */
	void testingFailed(UUID orgId, UUID taskId, UUID actor, String feedback);

	/** The person who made the latest submission, or null. */
	UUID latestSubmitter(UUID orgId, UUID taskId);

	record TestingTask(UUID projectId, String status, UUID jobRoleId) {
	}

}
