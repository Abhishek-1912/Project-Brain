package com.projectbrain.delivery.api;

import java.util.Optional;
import java.util.UUID;

public interface PullRequestReader {

	/** state is OPEN, MERGED or CLOSED. approvedSha is null until a person approves the head commit. */
	record TaskPullRequest(UUID id, int number, String url, String state, String branch, String headSha,
			String approvedSha) {
	}

	/** The task's open pull request, or else its newest one. Must run inside OrgTx.inOrg for the organization. */
	Optional<TaskPullRequest> forTask(UUID orgId, UUID taskId);

}
