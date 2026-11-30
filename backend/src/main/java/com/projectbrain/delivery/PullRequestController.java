package com.projectbrain.delivery;

import java.util.UUID;

import com.projectbrain.delivery.api.PullRequestReader.TaskPullRequest;
import com.projectbrain.organization.api.OrgTx;
import com.projectbrain.organization.api.Permission;
import com.projectbrain.shared.web.NotFoundException;
import com.projectbrain.task.api.TaskRunAccess;
import org.springframework.web.bind.annotation.GetMapping;
import org.springframework.web.bind.annotation.PathVariable;
import org.springframework.web.bind.annotation.RestController;

@RestController
class PullRequestController {

	private final OrgTx orgTx;

	private final PullRequestStore pullRequests;

	private final TaskRunAccess tasks;

	PullRequestController(OrgTx orgTx, PullRequestStore pullRequests, TaskRunAccess tasks) {
		this.orgTx = orgTx;
		this.pullRequests = pullRequests;
		this.tasks = tasks;
	}

	/** The task's open pull request, or its newest one. */
	@GetMapping("/api/v1/organizations/{orgId}/tasks/{taskId}/pull-request")
	TaskPullRequest forTask(@PathVariable UUID orgId, @PathVariable UUID taskId) {
		return orgTx.inOrg(orgId, Permission.VIEW, () -> {
			tasks.find(orgId, taskId).orElseThrow(() -> new NotFoundException("Task not found."));
			return pullRequests.forTask(orgId, taskId)
				.orElseThrow(() -> new NotFoundException("This task has no pull request."));
		});
	}

}
