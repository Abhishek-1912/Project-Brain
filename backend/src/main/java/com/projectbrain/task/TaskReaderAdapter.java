package com.projectbrain.task;

import java.util.Collection;
import java.util.HashSet;
import java.util.List;
import java.util.Map;
import java.util.UUID;
import java.util.stream.Collectors;

import com.projectbrain.organization.api.OrgTx;
import com.projectbrain.organization.api.Permission;
import com.projectbrain.shared.web.PageParams;
import com.projectbrain.shared.web.UnprocessableException;
import com.projectbrain.task.TaskService.TaskFilter;
import com.projectbrain.task.api.TaskReader;
import com.projectbrain.team.api.JobRoleLookup;
import org.springframework.jdbc.core.simple.JdbcClient;
import org.springframework.stereotype.Component;

@Component
class TaskReaderAdapter implements TaskReader {

	private final TaskService tasks;

	private final OrgTx orgTx;

	private final JobRoleLookup jobRoles;

	private final JdbcClient jdbc;

	TaskReaderAdapter(TaskService tasks, OrgTx orgTx, JobRoleLookup jobRoles, JdbcClient jdbc) {
		this.jdbc = jdbc;
		this.tasks = tasks;
		this.orgTx = orgTx;
		this.jobRoles = jobRoles;
	}

	@Override
	public List<String> activeJobRoles(UUID orgId) {
		return orgTx.inOrg(orgId, Permission.VIEW, () -> jobRoles.activeNames(orgId));
	}

	@Override
	public Map<UUID, TaskHeading> headings(UUID orgId, Collection<UUID> taskIds) {
		if (taskIds.isEmpty()) {
			return Map.of();
		}
		return orgTx.inOrg(orgId, Permission.VIEW, () -> jdbc.sql("""
				SELECT id, title, status FROM brain.tasks WHERE organization_id = :orgId AND id IN (:ids)
				""")
			.param("orgId", orgId)
			.param("ids", new HashSet<>(taskIds))
			.query((row, rowNumber) -> Map.entry(row.getObject("id", UUID.class),
					new TaskHeading(row.getString("title"), row.getString("status"))))
			.list()
			.stream()
			.collect(Collectors.toMap(Map.Entry::getKey, Map.Entry::getValue)));
	}

	@Override
	public List<TaskSummary> list(UUID orgId, UUID projectId, String status) {
		return tasks.list(orgId, projectId, TaskFilter.of(parse(status), null), PageParams.of(0, 100))
			.items()
			.stream()
			.map(task -> new TaskSummary(task.id(), task.title(), task.description(), task.status().name(),
					task.priority().name(), task.assigneeId(), task.dueDate(), task.type().name(),
					task.severity() == null ? null : task.severity().name(), task.stepsToReproduce(),
					task.expectedResult(), task.actualResult(), task.defectOfTaskId()))
			.toList();
	}

	private static TaskStatus parse(String status) {
		if (status == null || status.isBlank()) {
			return null;
		}
		try {
			return TaskStatus.valueOf(status.strip());
		}
		catch (IllegalArgumentException ex) {
			throw new UnprocessableException("status must be BACKLOG, TODO, IN_PROGRESS, IN_TESTING, IN_REVIEW, APPROVED, or DONE.");
		}
	}

}
