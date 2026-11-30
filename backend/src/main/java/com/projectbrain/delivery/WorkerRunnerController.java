package com.projectbrain.delivery;

import java.util.UUID;

import com.projectbrain.organization.api.OrgTx;
import com.projectbrain.organization.api.Permission;
import org.springframework.web.bind.annotation.GetMapping;
import org.springframework.web.bind.annotation.PathVariable;
import org.springframework.web.bind.annotation.RestController;

/** Which worker runner this server uses, so Owners and Admins can see whether coding runs can start. */
@RestController
class WorkerRunnerController {

	private final OrgTx orgTx;

	private final WorkerProperties workers;

	private final GitHubProperties github;

	WorkerRunnerController(OrgTx orgTx, WorkerProperties workers, GitHubProperties github) {
		this.orgTx = orgTx;
		this.workers = workers;
		this.github = github;
	}

	@GetMapping("/api/v1/organizations/{orgId}/worker-runner")
	RunnerView runner(@PathVariable UUID orgId) {
		return orgTx.inOrg(orgId, Permission.VIEW_AUDIT, () -> new RunnerView(workers.runner(),
				!"github-actions".equals(workers.runner())
						|| (workers.workersRepo() != null && workers.workersInstallationId() != null),
				github.configured()));
	}

	record RunnerView(String runner, boolean configured, boolean githubConfigured) {
	}

}
