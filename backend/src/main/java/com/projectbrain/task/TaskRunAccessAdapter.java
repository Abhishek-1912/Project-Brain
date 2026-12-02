package com.projectbrain.task;

import java.util.List;
import java.util.Optional;
import java.util.UUID;

import com.projectbrain.task.api.TaskRunAccess;
import org.springframework.jdbc.core.simple.JdbcClient;
import org.springframework.stereotype.Component;

@Component
class TaskRunAccessAdapter implements TaskRunAccess {

	private final TaskRepository tasks;

	private final JdbcClient jdbc;

	TaskRunAccessAdapter(TaskRepository tasks, JdbcClient jdbc) {
		this.tasks = tasks;
		this.jdbc = jdbc;
	}

	@Override
	public Optional<RunnableTask> find(UUID orgId, UUID taskId) {
		return tasks.findByOrganizationIdAndId(orgId, taskId).map(task -> view(orgId, task));
	}

	@Override
	public Optional<RunnableTask> lock(UUID orgId, UUID taskId) {
		return tasks.lockByOrganizationIdAndId(orgId, taskId).map(task -> view(orgId, task));
	}

	@Override
	public void setStatus(UUID orgId, UUID taskId, String status) {
		tasks.findByOrganizationIdAndId(orgId, taskId).ifPresent(task -> {
			task.setStatus(TaskStatus.valueOf(status));
			tasks.saveAndFlush(task);
		});
	}

	@Override
	public List<String> rejectionComments(UUID orgId, UUID taskId) {
		return jdbc.sql("""
				SELECT comment FROM brain.task_reviews
				WHERE organization_id = :orgId AND task_id = :taskId AND action IN ('REJECTED', 'TESTING_FAILED')
				ORDER BY created_at, id
				""")
			.param("orgId", orgId)
			.param("taskId", taskId)
			.query(String.class)
			.list();
	}

	@Override
	public List<String> unfinishedPrerequisites(UUID orgId, UUID taskId) {
		return jdbc.sql("""
				SELECT t.title FROM brain.task_dependencies d
				JOIN brain.tasks t ON t.organization_id = d.organization_id AND t.id = d.depends_on_task_id
				WHERE d.organization_id = :orgId AND d.task_id = :taskId AND t.status <> 'DONE'
				ORDER BY t.title
				""")
			.param("orgId", orgId)
			.param("taskId", taskId)
			.query(String.class)
			.list();
	}

	private RunnableTask view(UUID orgId, Task task) {
		UUID story = jdbc.sql("SELECT source_story_id FROM brain.tasks WHERE organization_id = :orgId AND id = :id")
			.param("orgId", orgId)
			.param("id", task.getId())
			.query((row, rowNumber) -> Optional.ofNullable(row.getObject("source_story_id", UUID.class)))
			.single()
			.orElse(null);
		return new RunnableTask(task.getId(), task.getProjectId(), task.getTitle(), task.getDescription(),
				task.getStatus().name(), task.getResponsibleJobRoleId(), story);
	}

}
