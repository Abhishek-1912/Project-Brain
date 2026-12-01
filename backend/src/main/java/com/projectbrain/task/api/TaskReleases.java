package com.projectbrain.task.api;

import java.util.Collection;
import java.util.List;
import java.util.Map;
import java.util.UUID;

/** Tasks as releases see them. Every method must run inside an organization transaction. */
public interface TaskReleases {

	/** The project's Done tasks and defects, newest first. */
	List<ReleaseTask> done(UUID orgId, UUID projectId);

	/** The project's defects that are not Done, worst first. */
	List<ReleaseTask> openDefects(UUID orgId, UUID projectId);

	/** These tasks of the project; ids that are not there are left out. */
	List<ReleaseTask> find(UUID orgId, UUID projectId, Collection<UUID> taskIds);

	/** As find, holding the tasks until the transaction ends, so none is reopened meanwhile. */
	List<ReleaseTask> lock(UUID orgId, UUID projectId, Collection<UUID> taskIds);

	/** The description of each of these tasks that has one. */
	Map<UUID, String> descriptions(UUID orgId, Collection<UUID> taskIds);

	/** False when the task's work needed testing and has not passed it, at the merged commit for merged code. */
	boolean testedForRelease(UUID orgId, UUID taskId);

	/** severity is null for a plain task. */
	record ReleaseTask(UUID id, String title, String type, String severity, String status) {
	}

}
