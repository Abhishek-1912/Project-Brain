package com.projectbrain.task.api;

import java.util.UUID;

/** Changes to a task's review that come from its pull request rather than from a person. */
public interface TaskApprovals {

	/**
	 * An approved task goes back to review, recorded as a STALE review in the approver's name. Must run inside an
	 * organization transaction. Does nothing if the task is not approved.
	 */
	void approvalStale(UUID orgId, UUID taskId);

	/** The task's pull request was merged: the task is Done, whatever its status. Must run inside an organization transaction. */
	void delivered(UUID orgId, UUID taskId);

	/**
	 * The task's pull request was closed without a merge: a task in review or approved goes back to In progress. Must
	 * run inside an organization transaction.
	 */
	void closedUnmerged(UUID orgId, UUID taskId);

	/**
	 * The task's pull request moved to a new head, already stored. For work that needs testing: an open round follows
	 * the new commit unless an agent is running, and work in review goes back to testing with a new round. Must run
	 * inside an organization transaction.
	 */
	void newCommits(UUID orgId, UUID taskId, String headSha);

}
