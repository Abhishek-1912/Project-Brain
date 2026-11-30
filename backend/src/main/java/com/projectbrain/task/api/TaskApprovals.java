package com.projectbrain.task.api;

import java.util.UUID;

/** Changes to a task's review that come from its pull request rather than from a person. */
public interface TaskApprovals {

	/**
	 * An approved task goes back to review, recorded as a STALE review in the approver's name. Must run inside an
	 * organization transaction. Does nothing if the task is not approved.
	 */
	void approvalStale(UUID orgId, UUID taskId);

}
