package com.projectbrain.task;

import java.util.HashMap;
import java.util.Map;
import java.util.Optional;
import java.util.UUID;

import com.projectbrain.audit.api.AuditLog;
import com.projectbrain.delivery.api.PullRequestReader;
import com.projectbrain.project.api.ProjectLookup;
import com.projectbrain.quality.api.RoundView;
import com.projectbrain.quality.api.Testing;
import org.springframework.stereotype.Component;

/** Which tasks need testing, and where a submission goes when they do. Every method must run inside an org transaction. */
@Component
class TestingRules {

	private final TaskContractStore contracts;

	private final ProjectLookup projects;

	private final Testing testing;

	private final PullRequestReader pullRequests;

	private final AuditLog auditLog;

	TestingRules(TaskContractStore contracts, ProjectLookup projects, Testing testing, PullRequestReader pullRequests,
			AuditLog auditLog) {
		this.contracts = contracts;
		this.projects = projects;
		this.testing = testing;
		this.pullRequests = pullRequests;
		this.auditLog = auditLog;
	}

	boolean requiresTesting(UUID orgId, Task task) {
		if (task.getType() == TaskType.DEFECT || task.getTestingMode() == TestingMode.ON) {
			return true;
		}
		if (task.getTestingMode() == TestingMode.OFF) {
			return false;
		}
		boolean code = contracts.current(orgId, task.getId())
			.map(contract -> "CODE_CHANGE".equals(contract.outputKind()))
			.orElse(false);
		return code && projects.testingRequiredForCode(orgId, task.getProjectId());
	}

	/**
	 * Opens a round at the open pull request's stored head. Audited as the actor, with source GITHUB when the merge
	 * watcher started it; skipped when there is nobody to record it as.
	 */
	void startTesting(UUID orgId, Task task, UUID actor, boolean fromGitHub) {
		String head = pullRequests.forTask(orgId, task.getId())
			.filter(pr -> "OPEN".equals(pr.state()))
			.map(PullRequestReader.TaskPullRequest::headSha)
			.orElse(null);
		UUID round = testing.openRound(orgId, task.getProjectId(), task.getId(), head);
		if (actor == null) {
			return;
		}
		Map<String, Object> metadata = new HashMap<>();
		metadata.put("projectId", task.getProjectId().toString());
		metadata.put("roundId", round.toString());
		if (fromGitHub) {
			metadata.put("source", "GITHUB");
		}
		auditLog.recordAs(actor, orgId, "TASK_TESTING_STARTED", "TASK", task.getId(), metadata);
	}

	/** True when the task's current work passed testing, at this commit when there is one. */
	boolean passedAt(UUID orgId, Task task, String approvedSha) {
		Optional<RoundView> latest = testing.latest(orgId, task.getId());
		if (latest.isEmpty()) {
			// Submitted before testing existed: the rule applies from the next submission.
			return true;
		}
		RoundView round = latest.get();
		return "PASSED".equals(round.status()) && (approvedSha == null || approvedSha.equals(round.testedSha()));
	}

	/** True when the task's latest round passed. */
	boolean hasPassed(UUID orgId, UUID taskId) {
		return testing.latest(orgId, taskId).map(round -> "PASSED".equals(round.status())).orElse(false);
	}

	void cancel(UUID orgId, UUID taskId, UUID actor) {
		testing.cancelOpenRound(orgId, taskId, actor);
	}

	void moveTestedCommit(UUID orgId, UUID taskId, String sha) {
		testing.updateTestedSha(orgId, taskId, sha);
	}

	Optional<RoundView> latest(UUID orgId, UUID taskId) {
		return testing.latest(orgId, taskId);
	}

}
