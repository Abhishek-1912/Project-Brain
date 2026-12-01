package com.projectbrain.task;

import java.util.HashSet;
import java.util.Optional;
import java.util.Set;
import java.util.UUID;

import com.projectbrain.identity.api.CurrentUserProvider;
import com.projectbrain.task.api.TaskJira;
import org.springframework.jdbc.core.simple.JdbcClient;
import org.springframework.stereotype.Component;
import org.springframework.transaction.annotation.Propagation;
import org.springframework.transaction.annotation.Transactional;

@Component
class TaskJiraAdapter implements TaskJira {

	private static final int MAX_TITLE = 200;

	private static final int MAX_DESCRIPTION = 10_000;

	private final TaskRepository tasks;

	private final JdbcClient jdbc;

	private final CurrentUserProvider currentUser;

	TaskJiraAdapter(TaskRepository tasks, JdbcClient jdbc, CurrentUserProvider currentUser) {
		this.tasks = tasks;
		this.jdbc = jdbc;
		this.currentUser = currentUser;
	}

	@Override
	@Transactional(propagation = Propagation.MANDATORY)
	public UUID createImported(UUID orgId, UUID projectId, String title, String description, String jiraIssueKey,
			String defectSeverity) {
		String cleanTitle = title == null || title.isBlank() ? jiraIssueKey : title.strip();
		Task task = new Task(UUID.randomUUID(), orgId, projectId, cut(cleanTitle, MAX_TITLE),
				description == null || description.isBlank() ? null : cut(description.strip(), MAX_DESCRIPTION),
				TaskStatus.BACKLOG, TaskPriority.MEDIUM, null, null, null, currentUser.get().id());
		if (defectSeverity != null) {
			task.makeDefect(DefectSeverity.valueOf(defectSeverity), null, null);
		}
		tasks.saveAndFlush(task);
		jdbc.sql("UPDATE brain.tasks SET jira_issue_key = :key WHERE organization_id = :orgId AND id = :id")
			.param("key", jiraIssueKey)
			.param("orgId", orgId)
			.param("id", task.getId())
			.update();
		return task.getId();
	}

	@Override
	public Set<String> jiraKeys(UUID orgId, UUID projectId) {
		return new HashSet<>(jdbc.sql("""
				SELECT jira_issue_key FROM brain.tasks
				WHERE organization_id = :orgId AND project_id = :projectId AND jira_issue_key IS NOT NULL
				""")
			.param("orgId", orgId)
			.param("projectId", projectId)
			.query(String.class)
			.list());
	}

	@Override
	public Optional<String> jiraKeyOf(UUID orgId, UUID taskId) {
		return jdbc.sql("SELECT jira_issue_key FROM brain.tasks WHERE organization_id = :orgId AND id = :id")
			.param("orgId", orgId)
			.param("id", taskId)
			.query(String.class)
			.optional()
			.filter(key -> key != null);
	}

	private static String cut(String value, int max) {
		return value.length() <= max ? value : value.substring(0, max);
	}

}
