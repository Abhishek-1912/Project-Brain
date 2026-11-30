package com.projectbrain.task.api;

import java.time.LocalDate;
import java.util.Collection;
import java.util.List;
import java.util.Map;
import java.util.UUID;

/** Lists a project's tasks as the current user, newest first, at most 100. Checks access itself. */
public interface TaskReader {

	List<TaskSummary> list(UUID orgId, UUID projectId, String status);

	/** Names of the organization's active job roles, which a new task must name one of. */
	List<String> activeJobRoles(UUID orgId);

	/** Title and status of these tasks. A task that no longer exists is absent. */
	Map<UUID, TaskHeading> headings(UUID orgId, Collection<UUID> taskIds);

	record TaskHeading(String title, String status) {
	}

	/** Defect fields are null for plain tasks. */
	record TaskSummary(UUID id, String title, String description, String status, String priority, UUID assigneeId,
			LocalDate dueDate, String type, String severity, String stepsToReproduce, String expectedResult,
			String actualResult, UUID defectOfTaskId) {
	}

}
