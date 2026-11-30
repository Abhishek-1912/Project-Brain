package com.projectbrain.task;

import java.util.Map;
import java.util.UUID;

import com.projectbrain.audit.api.AuditLog;
import com.projectbrain.task.api.TaskApprovals;
import org.springframework.jdbc.core.simple.JdbcClient;
import org.springframework.stereotype.Component;

@Component
class TaskApprovalsAdapter implements TaskApprovals {

	private final TaskRepository tasks;

	private final JdbcClient jdbc;

	private final AuditLog auditLog;

	TaskApprovalsAdapter(TaskRepository tasks, JdbcClient jdbc, AuditLog auditLog) {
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
			.filter(task -> task.getStatus() == TaskStatus.IN_REVIEW || task.getStatus() == TaskStatus.APPROVED)
			.ifPresent(task -> {
				task.setStatus(TaskStatus.IN_PROGRESS);
				tasks.saveAndFlush(task);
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
