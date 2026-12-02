package com.projectbrain.task.api;

import java.util.List;
import java.util.Optional;
import java.util.UUID;

/** What agent runs need from tasks. Every method must run inside an organization transaction. */
public interface TaskRunAccess {

	Optional<RunnableTask> find(UUID orgId, UUID taskId);

	/** Like find, and holds the task until the transaction ends. */
	Optional<RunnableTask> lock(UUID orgId, UUID taskId);

	/** Moves a task for a run, without the checks that apply to a person changing it by hand. */
	void setStatus(UUID orgId, UUID taskId, String status);

	/** Every rejection comment on the task, oldest first. */
	List<String> rejectionComments(UUID orgId, UUID taskId);

	/** Titles of the tasks this one waits for that are not Done. */
	default List<String> unfinishedPrerequisites(UUID orgId, UUID taskId) {
		return List.of();
	}

	/** sourceStoryId and jobRoleId may be null. */
	record RunnableTask(UUID id, UUID projectId, String title, String description, String status, UUID jobRoleId,
			UUID sourceStoryId) {
	}

}
