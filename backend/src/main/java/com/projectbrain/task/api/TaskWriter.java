package com.projectbrain.task.api;

import java.util.UUID;

/** Creates Backlog tasks as the current user, with the app's permission and project checks. */
public interface TaskWriter {

	UUID create(UUID orgId, UUID projectId, String title, String description, String priority, String jobRoleName);

	/**
	 * Puts a task in review for an agent run, recorded as submitted by the person who started it. Must run inside an
	 * organization transaction for that person, whom the caller has already checked may edit tasks.
	 */
	void submitFromAgent(UUID orgId, UUID taskId, UUID actorId, UUID runId);

}
