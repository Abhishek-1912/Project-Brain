package com.projectbrain.task;

import java.util.Map;
import java.util.UUID;

import com.projectbrain.agent.api.AgentRunGuard;
import com.projectbrain.audit.api.AuditLog;
import com.projectbrain.task.api.TaskApprovals;
import com.projectbrain.task.api.TaskTesting;
import org.springframework.jdbc.core.simple.JdbcClient;
import org.springframework.stereotype.Component;

@Component
class TaskApprovalsAdapter implements TaskApprovals {

	private final TaskRepository tasks;

	private final JdbcClient jdbc;

	private final AuditLog auditLog;

	private final TestingRules testing;

	private final AgentRunGuard agentRuns;

	private final TaskTesting taskTesting;

	TaskApprovalsAdapter(TaskRepository tasks, JdbcClient jdbc, AuditLog auditLog, TestingRules testing,
			AgentRunGuard agentRuns, TaskTesting taskTesting) {
		this.testing = testing;
		this.agentRuns = agentRuns;
		this.taskTesting = taskTesting;
		this.tasks = tasks;
		this.jdbc = jdbc;
		this.auditLog = auditLog;
	}

	@Override
	public void delivered(UUID orgId, UUID taskId) {
		tasks.lockByOrganizationIdAndId(orgId, taskId)
			.filter(task -> task.getStatus() != TaskStatus.DONE)
			.ifPresent(task -> {
				task.setStatus(TaskStatus.DONE);
				tasks.saveAndFlush(task);
			});
	}

	@Override
	public void closedUnmerged(UUID orgId, UUID taskId) {
		tasks.lockByOrganizationIdAndId(orgId, taskId)
			.filter(task -> task.getStatus() == TaskStatus.IN_TESTING || task.getStatus() == TaskStatus.IN_REVIEW
					|| task.getStatus() == TaskStatus.APPROVED)
			.ifPresent(task -> {
				if (task.getStatus() == TaskStatus.IN_TESTING) {
					testing.cancel(orgId, taskId, taskTesting.latestSubmitter(orgId, taskId));
				}
				task.setStatus(TaskStatus.IN_PROGRESS);
				tasks.saveAndFlush(task);
			});
	}

	@Override
	public void newCommits(UUID orgId, UUID taskId, String headSha) {
		tasks.lockByOrganizationIdAndId(orgId, taskId)
			.ifPresent(task -> {
				if (task.getStatus() == TaskStatus.IN_TESTING) {
					// Followed even if testing was since switched off, or sign-off could never match the head again.
					if (!agentRuns.hasActiveRun(orgId, taskId)) {
						testing.moveTestedCommit(orgId, taskId, headSha);
					}
				}
				else if (task.getStatus() == TaskStatus.IN_REVIEW && testing.requiresTesting(orgId, task)) {
					boolean testedHere = testing.latest(orgId, taskId)
						.map(round -> !"PASSED".equals(round.status()) || headSha.equals(round.testedSha()))
						.orElse(true);
					if (!testedHere) {
						task.setStatus(TaskStatus.IN_TESTING);
						tasks.saveAndFlush(task);
						testing.startTesting(orgId, task, taskTesting.latestSubmitter(orgId, taskId), true);
					}
				}
			});
	}

	@Override
	public void approvalStale(UUID orgId, UUID taskId) {
		tasks.lockByOrganizationIdAndId(orgId, taskId)
			.filter(task -> task.getStatus() == TaskStatus.APPROVED)
			.ifPresent(task -> {
				UUID approver = jdbc.sql("""
						SELECT actor_id FROM brain.task_reviews
						WHERE organization_id = :orgId AND task_id = :taskId AND action = 'APPROVED'
						ORDER BY created_at DESC, id LIMIT 1
						""")
					.param("orgId", orgId)
					.param("taskId", taskId)
					.query(UUID.class)
					.single();
				task.setStatus(TaskStatus.IN_REVIEW);
				tasks.saveAndFlush(task);
				jdbc.sql("""
						INSERT INTO brain.task_reviews (id, organization_id, project_id, task_id, task_version, action,
						    actor_id, job_role_id, comment)
						VALUES (:id, :orgId, :projectId, :taskId, :version, 'STALE', :actor, :jobRoleId,
						        'New commits arrived after approval.')
						""")
					.param("id", UUID.randomUUID())
					.param("orgId", orgId)
					.param("projectId", task.getProjectId())
					.param("taskId", taskId)
					.param("version", task.getVersion())
					.param("actor", approver)
					.param("jobRoleId", task.getResponsibleJobRoleId())
					.update();
				auditLog.recordAs(approver, orgId, "TASK_APPROVAL_STALE", "TASK", taskId,
						Map.of("projectId", task.getProjectId().toString()));
			});
	}

}
