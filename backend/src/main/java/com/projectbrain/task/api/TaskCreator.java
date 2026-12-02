package com.projectbrain.task.api;

import java.util.List;
import java.util.UUID;

public interface TaskCreator {

	/**
	 * Must run inside an organization transaction. The database allows only one task per story. The task gets contract
	 * version 1 from the story, linking the architecture when the project has an approved one.
	 */
	UUID createFromStory(UUID orgId, UUID projectId, UUID storyId, String title, String description, String priority,
			UUID jobRoleId, List<String> acceptanceCriteria, UUID approvedArchitectureVersionId);

	/** Must run inside an organization transaction. No agent starts the task until the prerequisite is Done. */
	default void dependsOn(UUID orgId, UUID taskId, UUID prerequisiteTaskId) {
	}

}
