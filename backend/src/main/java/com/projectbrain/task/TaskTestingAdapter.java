package com.projectbrain.task;

import java.sql.Types;
import java.util.Optional;
import java.util.UUID;

import com.projectbrain.shared.web.ConflictException;
import com.projectbrain.task.api.TaskTesting;
import org.springframework.jdbc.core.simple.JdbcClient;
import org.springframework.stereotype.Component;

@Component
class TaskTestingAdapter implements TaskTesting {

	/** task_reviews.comment holds at most this many characters. */
	private static final int COMMENT_LIMIT = 2000;

	private final TaskRepository tasks;

	private final JdbcClient jdbc;

	TaskTestingAdapter(TaskRepository tasks, JdbcClient jdbc) {
		this.tasks = tasks;
		this.jdbc = jdbc;
	}

	@Override
	public Optional<TestingTask> find(UUID orgId, UUID taskId) {
		return tasks.findByOrganizationIdAndId(orgId, taskId)
			.map(task -> new TestingTask(task.getProjectId(), task.getStatus().name(), task.getResponsibleJobRoleId()));
	}

	@Override
	public void testingPassed(UUID orgId, UUID taskId, UUID actor) {
		move(orgId, taskId, actor, TaskStatus.IN_REVIEW, "TESTING_PASSED", null);
	}

	@Override
	public void testingFailed(UUID orgId, UUID taskId, UUID actor, String feedback) {
		String comment = feedback.length() <= COMMENT_LIMIT ? feedback : feedback.substring(0, COMMENT_LIMIT - 1) + "…";
		move(orgId, taskId, actor, TaskStatus.IN_PROGRESS, "TESTING_FAILED", comment);
	}

	@Override
	public UUID latestSubmitter(UUID orgId, UUID taskId) {
		return jdbc.sql("""
				SELECT actor_id FROM brain.task_reviews
				WHERE organization_id = :orgId AND task_id = :taskId AND action = 'SUBMITTED'
				ORDER BY task_version DESC, created_at DESC, id DESC
				LIMIT 1
				""")
			.param("orgId", orgId)
			.param("taskId", taskId)
			.query(UUID.class)
			.optional()
			.orElse(null);
	}

	private void move(UUID orgId, UUID taskId, UUID actor, TaskStatus next, String action, String comment) {
		Task task = tasks.lockByOrganizationIdAndId(orgId, taskId)
			.filter(found -> found.getStatus() == TaskStatus.IN_TESTING)
			.orElseThrow(() -> new ConflictException("The task is not in testing."));
		task.setStatus(next);
		tasks.saveAndFlush(task);
		jdbc.sql("""
				INSERT INTO brain.task_reviews (id, organization_id, project_id, task_id, task_version, action, actor_id,
				    job_role_id, comment)
				VALUES (:id, :orgId, :projectId, :taskId, :version, :action, :actor, :jobRoleId, :comment)
				""")
			.param("id", UUID.randomUUID())
			.param("orgId", orgId)
			.param("projectId", task.getProjectId())
			.param("taskId", taskId)
			.param("version", task.getVersion())
			.param("action", action)
			.param("actor", actor)
			.param("jobRoleId", task.getResponsibleJobRoleId(), Types.OTHER)
			.param("comment", comment, Types.VARCHAR)
			.update();
	}

}
