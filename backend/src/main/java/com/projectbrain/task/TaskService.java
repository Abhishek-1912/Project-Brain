package com.projectbrain.task;

import java.time.LocalDate;
import java.time.OffsetDateTime;
import java.util.ArrayList;
import java.util.List;
import java.util.Map;
import java.util.Objects;
import java.util.Optional;
import java.util.UUID;

import com.projectbrain.agent.api.AgentRunGuard;
import com.projectbrain.audit.api.AuditLog;
import com.projectbrain.identity.api.CurrentUserProvider;
import com.projectbrain.organization.api.OrgTx;
import com.projectbrain.organization.api.Permission;
import com.projectbrain.project.api.ProjectLookup;
import com.projectbrain.project.api.ProjectStatus;
import com.projectbrain.quality.api.Releases;
import com.projectbrain.shared.web.ConflictException;
import com.projectbrain.shared.web.NotFoundException;
import com.projectbrain.shared.web.PageParams;
import com.projectbrain.shared.web.PageResponse;
import com.projectbrain.shared.web.UnprocessableException;
import com.projectbrain.task.api.TaskCreator;
import com.projectbrain.team.api.JobRoleLookup;
import jakarta.persistence.criteria.CriteriaBuilder;
import jakarta.persistence.criteria.Expression;
import jakarta.persistence.criteria.Order;
import jakarta.persistence.criteria.Predicate;
import jakarta.persistence.criteria.Root;
import org.springframework.data.domain.PageRequest;
import org.springframework.data.domain.Sort;
import org.springframework.data.jpa.domain.Specification;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Propagation;
import org.springframework.transaction.annotation.Transactional;

@Service
class TaskService implements TaskCreator {

	private static final Sort NEWEST_FIRST = Sort.by(Sort.Order.desc("createdAt"), Sort.Order.asc("id"));

	private final TaskRepository tasks;

	private final OrgTx orgTx;

	private final ProjectLookup projects;

	private final CurrentUserProvider currentUser;

	private final AuditLog auditLog;

	private final JobRoleLookup jobRoles;

	private final TaskContractService contracts;

	private final AgentRunGuard agentRuns;

	private final Releases releases;

	private final TestingRules testing;

	private final org.springframework.jdbc.core.simple.JdbcClient jdbc;

	TaskService(org.springframework.jdbc.core.simple.JdbcClient jdbc, TaskRepository tasks, OrgTx orgTx, ProjectLookup projects, CurrentUserProvider currentUser,
			AuditLog auditLog, JobRoleLookup jobRoles, TaskContractService contracts, AgentRunGuard agentRuns,
			Releases releases, TestingRules testing) {
		this.jdbc = jdbc;
		this.testing = testing;
		this.releases = releases;
		this.agentRuns = agentRuns;
		this.contracts = contracts;
		this.jobRoles = jobRoles;
		this.tasks = tasks;
		this.orgTx = orgTx;
		this.projects = projects;
		this.currentUser = currentUser;
		this.auditLog = auditLog;
	}

	PageResponse<TaskView> list(UUID orgId, UUID projectId, TaskFilter filter, PageParams paging) {
		return orgTx.inOrg(orgId, Permission.VIEW, () -> {
			projects.requireStatus(orgId, projectId);
			boolean defectOrder = filter.type() == TaskType.DEFECT;
			Specification<Task> spec = (root, query, builder) -> {
				List<Predicate> predicates = new ArrayList<>();
				predicates.add(builder.equal(root.get("organizationId"), orgId));
				predicates.add(builder.equal(root.get("projectId"), projectId));
				if (filter.status() != null) {
					predicates.add(builder.equal(root.get("status"), filter.status()));
				}
				if (filter.assigneeId() != null) {
					predicates.add(builder.equal(root.get("assigneeId"), filter.assigneeId()));
				}
				if (filter.type() != null) {
					predicates.add(builder.equal(root.get("type"), filter.type()));
				}
				if (filter.severity() != null) {
					predicates.add(builder.equal(root.get("severity"), filter.severity()));
				}
				if (filter.open() != null) {
					predicates.add(filter.open() ? builder.notEqual(root.get("status"), TaskStatus.DONE)
							: builder.equal(root.get("status"), TaskStatus.DONE));
				}
				// Count queries return Long and must not be ordered.
				if (defectOrder && query.getResultType() != Long.class && query.getResultType() != long.class) {
					query.orderBy(defectOrder(root, builder));
				}
				return builder.and(predicates.toArray(Predicate[]::new));
			};
			long total = tasks.count(spec);
			Sort sort = defectOrder ? Sort.unsorted() : NEWEST_FIRST;
			// Checked first because the query layer cannot express an offset beyond the int range.
			List<TaskView> items = paging.offset() >= total ? List.of()
					: tasks.findAll(spec, PageRequest.of(paging.page(), paging.size(), sort))
						.map(TaskView::from)
						.getContent();
			return new PageResponse<>(items, paging.page(), paging.size(), total);
		});
	}

	/** Open before Done, then Critical to Low, then newest. */
	private static List<Order> defectOrder(Root<Task> root, CriteriaBuilder builder) {
		Expression<Integer> closed = builder.<Integer>selectCase()
			.when(builder.equal(root.get("status"), TaskStatus.DONE), 1)
			.otherwise(0);
		Expression<Integer> rank = builder.<Integer>selectCase()
			.when(builder.equal(root.get("severity"), DefectSeverity.CRITICAL), 0)
			.when(builder.equal(root.get("severity"), DefectSeverity.HIGH), 1)
			.when(builder.equal(root.get("severity"), DefectSeverity.MEDIUM), 2)
			.otherwise(3);
		return List.of(builder.asc(closed), builder.asc(rank), builder.desc(root.get("createdAt")),
				builder.asc(root.get("id")));
	}

	List<TaskView> defectsOf(UUID orgId, UUID taskId) {
		return orgTx.inOrg(orgId, Permission.VIEW, () -> {
			Task source = require(orgId, taskId);
			Specification<Task> spec = (root, query, builder) -> {
				query.orderBy(defectOrder(root, builder));
				return builder.and(builder.equal(root.get("organizationId"), orgId),
						builder.equal(root.get("projectId"), source.getProjectId()),
						builder.equal(root.get("defectOfTaskId"), taskId));
			};
			return tasks.findAll(spec, PageRequest.of(0, 100)).map(TaskView::from).getContent();
		});
	}

	/** A defect of a Done task, in that task's project, with its job role. */
	TaskView reportDefect(UUID orgId, UUID sourceId, DefectReport report) {
		UUID userId = currentUser.get().id();
		return orgTx.inOrg(orgId, Permission.EDIT_TASKS, () -> {
			Task source = require(orgId, sourceId);
			requireWritableProject(orgId, source.getProjectId());
			requireDefectSource(orgId, source.getProjectId(), sourceId);
			String title = report.title() != null ? report.title().strip()
					: cut("Defect: " + source.getTitle(), 200);
			Task task = new Task(UUID.randomUUID(), orgId, source.getProjectId(), title, report.description(),
					TaskStatus.BACKLOG, TaskPriority.MEDIUM, null, null, source.getResponsibleJobRoleId(), userId);
			task.makeDefect(report.severity(), sourceId, foundInRelease(orgId, sourceId));
			task.setStepsToReproduce(report.stepsToReproduce());
			task.setExpectedResult(report.expectedResult());
			task.setActualResult(report.actualResult());
			tasks.saveAndFlush(task);
			auditDefect(task);
			return TaskView.from(task);
		});
	}

	private void auditDefect(Task task) {
		Map<String, Object> metadata = new java.util.HashMap<>();
		metadata.put("projectId", task.getProjectId().toString());
		metadata.put("severity", task.getSeverity().name());
		if (task.getDefectOfTaskId() != null) {
			metadata.put("defectOfTaskId", task.getDefectOfTaskId().toString());
		}
		auditLog.record(task.getOrganizationId(), "DEFECT_REPORTED", "TASK", task.getId(), metadata);
	}

	private void requireDefectSource(UUID orgId, UUID projectId, UUID sourceId) {
		boolean ok = tasks.findByOrganizationIdAndId(orgId, sourceId)
			.filter(source -> source.getProjectId().equals(projectId) && source.getStatus() == TaskStatus.DONE)
			.isPresent();
		if (!ok) {
			throw new UnprocessableException("A defect can only be linked to a Done task in the same project.");
		}
	}

	private static String cut(String text, int max) {
		return text.length() <= max ? text : text.substring(0, max);
	}

	private static void requireDefectFields(NewTask request) {
		boolean defect = request.type() == TaskType.DEFECT;
		if (defect && request.severity() == null) {
			throw new UnprocessableException("A defect needs a severity.");
		}
		if (!defect && (request.severity() != null || request.stepsToReproduce() != null
				|| request.expectedResult() != null || request.actualResult() != null
				|| request.defectOfTaskId() != null)) {
			throw new UnprocessableException("Only defects have a severity and defect details.");
		}
	}

	TaskView create(UUID orgId, UUID projectId, NewTask request) {
		UUID userId = currentUser.get().id();
		if (isReviewControlled(request.status())) {
			throw new UnprocessableException("A new task cannot start in review or done.");
		}
		requireDefectFields(request);
		return orgTx.inOrg(orgId, Permission.EDIT_TASKS, () -> {
			requireWritableProject(orgId, projectId);
			if (request.assigneeId() != null) {
				requireMember(orgId, request.assigneeId());
			}
			jobRoles.requireActive(orgId, request.responsibleJobRoleId());
			if (request.defectOfTaskId() != null) {
				requireDefectSource(orgId, projectId, request.defectOfTaskId());
			}
			Task task = new Task(UUID.randomUUID(), orgId, projectId, request.title(), request.description(),
					request.status() == null ? TaskStatus.BACKLOG : request.status(),
					request.priority() == null ? TaskPriority.MEDIUM : request.priority(), request.assigneeId(),
					request.dueDate(), request.responsibleJobRoleId(), userId);
			if (request.type() == TaskType.DEFECT) {
				task.makeDefect(request.severity(), request.defectOfTaskId(), request.defectOfTaskId() == null ? null
						: foundInRelease(orgId, request.defectOfTaskId()));
				task.setStepsToReproduce(request.stepsToReproduce());
				task.setExpectedResult(request.expectedResult());
				task.setActualResult(request.actualResult());
			}
			tasks.saveAndFlush(task);
			auditLog.record(orgId, "TASK_CREATED", "TASK", task.getId(),
					Map.of("projectId", projectId.toString(), "status", task.getStatus().name()));
			if (task.getType() == TaskType.DEFECT) {
				auditDefect(task);
			}
			return TaskView.from(task);
		});
	}

	@Override
	@Transactional(propagation = Propagation.MANDATORY)
	public UUID createFromStory(UUID orgId, UUID projectId, UUID storyId, String title, String description,
			String priority, UUID jobRoleId, List<String> acceptanceCriteria, UUID approvedArchitectureVersionId) {
		Task task = new Task(UUID.randomUUID(), orgId, projectId, title, description, TaskStatus.BACKLOG,
				TaskPriority.valueOf(priority), null, null, jobRoleId, currentUser.get().id());
		task.setSourceStoryId(storyId);
		tasks.saveAndFlush(task);
		contracts.createFromStory(orgId, projectId, task.getId(), jobRoleId, storyId, title, acceptanceCriteria,
				approvedArchitectureVersionId != null);
		return task.getId();
	}

	@Override
	public void dependsOn(UUID orgId, UUID taskId, UUID prerequisiteTaskId) {
		jdbc.sql("""
				INSERT INTO brain.task_dependencies (organization_id, task_id, depends_on_task_id)
				VALUES (:orgId, :taskId, :prerequisite)
				ON CONFLICT DO NOTHING
				""")
			.param("orgId", orgId)
			.param("taskId", taskId)
			.param("prerequisite", prerequisiteTaskId)
			.update();
	}

	TaskView get(UUID orgId, UUID taskId) {
		return orgTx.inOrg(orgId, Permission.VIEW, () -> TaskView.from(require(orgId, taskId)));
	}

	TaskView update(UUID orgId, UUID taskId, TaskPatch patch) {
		return orgTx.inOrg(orgId, Permission.EDIT_TASKS, () -> {
			Task task = require(orgId, taskId);
			requireWritableProject(orgId, task.getProjectId());
			if (task.getVersion() != patch.version()) {
				throw new ConflictException("The task was changed by someone else. Reload and try again.");
			}
			rejectExplicitNull(patch.title(), "title");
			rejectExplicitNull(patch.status(), "status");
			rejectExplicitNull(patch.priority(), "priority");
			applyDefectFields(task, patch);
			applyTestingMode(orgId, task, patch);
			if (patch.status() != null && patch.status().get() != task.getStatus()) {
				requireNoAgentRun(orgId, taskId);
				if (task.getStatus() == TaskStatus.DONE) {
					requireNotReleased(orgId, taskId);
				}
			}
			UUID nextRole = requireAllowedReviewChange(orgId, task, patch);
			// A task without a job role skips the review flow, but not testing.
			if (nextRole == null && patch.status() != null && patch.status().get() == TaskStatus.DONE
					&& task.getStatus() != TaskStatus.DONE && testing.requiresTesting(orgId, task)
					&& !testing.hasPassed(orgId, taskId)) {
				throw new ConflictException("This work has not passed testing. Set a job role and submit it.");
			}
			task.setResponsibleJobRoleId(nextRole);
			if (patch.assigneeId() != null) {
				UUID assignee = patch.assigneeId().orElse(null);
				if (assignee != null && !Objects.equals(assignee, task.getAssigneeId())) {
					requireMember(orgId, assignee);
				}
				task.setAssigneeId(assignee);
			}
			if (patch.title() != null) {
				task.setTitle(patch.title().get());
			}
			if (patch.description() != null) {
				task.setDescription(patch.description().orElse(null));
			}
			if (patch.status() != null) {
				task.setStatus(patch.status().get());
			}
			if (patch.priority() != null) {
				task.setPriority(patch.priority().get());
			}
			if (patch.dueDate() != null) {
				task.setDueDate(patch.dueDate().orElse(null));
			}
			// Hibernate writes and bumps the version only when a value actually changed.
			tasks.saveAndFlush(task);
			return TaskView.from(task);
		});
	}

	void delete(UUID orgId, UUID taskId) {
		orgTx.inOrg(orgId, Permission.EDIT_TASKS, () -> {
			Task task = require(orgId, taskId);
			requireWritableProject(orgId, task.getProjectId());
			requireNoAgentRun(orgId, taskId);
			requireNotReleased(orgId, taskId);
			tasks.delete(task);
			tasks.flush();
			auditLog.record(orgId, "TASK_DELETED", "TASK", taskId,
					Map.of("title", task.getTitle(), "projectId", task.getProjectId().toString()));
			return null;
		});
	}

	/** Enforces that a task with a responsible role reaches review and done only through the review flow. */
	private UUID requireAllowedReviewChange(UUID orgId, Task task, TaskPatch patch) {
		UUID currentRole = task.getResponsibleJobRoleId();
		UUID nextRole = currentRole;
		if (patch.responsibleJobRoleId() != null) {
			if (patch.responsibleJobRoleId().isEmpty()) {
				if (currentRole != null) {
					throw new UnprocessableException("A responsible job role cannot be cleared.");
				}
			}
			else {
				nextRole = patch.responsibleJobRoleId().get();
			}
		}
		boolean roleChanged = !Objects.equals(currentRole, nextRole);
		if (roleChanged) {
			if (task.getStatus() == TaskStatus.IN_REVIEW || task.getStatus() == TaskStatus.APPROVED
					|| task.getStatus() == TaskStatus.IN_TESTING) {
				throw new ConflictException("Move the task out of review before changing its job role.");
			}
			if (currentRole != null && task.getStatus() == TaskStatus.DONE) {
				throw new ConflictException("Reopen the task before changing it.");
			}
			jobRoles.requireActive(orgId, nextRole);
		}
		if (nextRole == null) {
			return null;
		}
		if (patch.status() != null && patch.status().get() != task.getStatus()
				&& (isReviewControlled(task.getStatus()) || isReviewControlled(patch.status().get()))) {
			throw new ConflictException("Use the review actions to move this task in or out of review.");
		}
		if (task.getStatus() == TaskStatus.DONE && changesContent(task, patch)) {
			throw new ConflictException("Reopen the task before changing it.");
		}
		return nextRole;
	}

	private static boolean isReviewControlled(TaskStatus status) {
		return status == TaskStatus.IN_TESTING || status == TaskStatus.IN_REVIEW || status == TaskStatus.APPROVED
				|| status == TaskStatus.DONE;
	}

	private static boolean changesContent(Task task, TaskPatch patch) {
		return changes(patch.title(), task.getTitle()) || changes(patch.description(), task.getDescription())
				|| changes(patch.priority(), task.getPriority()) || changes(patch.assigneeId(), task.getAssigneeId())
				|| changes(patch.dueDate(), task.getDueDate());
	}

	private void applyTestingMode(UUID orgId, Task task, TaskPatch patch) {
		if (patch.testingMode() == null) {
			return;
		}
		rejectExplicitNull(patch.testingMode(), "testingMode");
		TestingMode mode = patch.testingMode().get();
		if (mode == task.getTestingMode()) {
			return;
		}
		if (task.getType() == TaskType.DEFECT && mode == TestingMode.OFF) {
			throw new UnprocessableException("Defects always need testing.");
		}
		if (task.getStatus() == TaskStatus.IN_TESTING || task.getStatus() == TaskStatus.IN_REVIEW
				|| task.getStatus() == TaskStatus.APPROVED) {
			throw new ConflictException("Change testing before the task is submitted.");
		}
		task.setTestingMode(mode);
		auditLog.record(orgId, "TASK_TESTING_MODE_CHANGED", "TASK", task.getId(),
				Map.of("projectId", task.getProjectId().toString(), "testingMode", mode.name()));
	}

	private static void applyDefectFields(Task task, TaskPatch patch) {
		if (patch.type() != null && patch.type().orElse(null) != task.getType()) {
			throw new UnprocessableException("A task's type cannot be changed.");
		}
		boolean touchesDefect = patch.severity() != null || patch.stepsToReproduce() != null
				|| patch.expectedResult() != null || patch.actualResult() != null;
		if (!touchesDefect) {
			return;
		}
		if (task.getType() != TaskType.DEFECT) {
			throw new UnprocessableException("Only defects have a severity and defect details.");
		}
		if (task.getStatus() == TaskStatus.DONE) {
			throw new ConflictException("Reopen the task before changing it.");
		}
		rejectExplicitNull(patch.severity(), "severity");
		if (patch.severity() != null) {
			task.setSeverity(patch.severity().get());
		}
		if (patch.stepsToReproduce() != null) {
			task.setStepsToReproduce(patch.stepsToReproduce().orElse(null));
		}
		if (patch.expectedResult() != null) {
			task.setExpectedResult(patch.expectedResult().orElse(null));
		}
		if (patch.actualResult() != null) {
			task.setActualResult(patch.actualResult().orElse(null));
		}
	}

	private static <T> boolean changes(Optional<T> requested, T current) {
		return requested != null && !Objects.equals(requested.orElse(null), current);
	}

	/** A signed-off release keeps its tasks as they were. Holds the task, so a sign-off in progress is seen. */
	private void requireNotReleased(UUID orgId, UUID taskId) {
		tasks.lockByOrganizationIdAndId(orgId, taskId);
		releases.signedOffReleaseOf(orgId, taskId).ifPresent(release -> {
			throw new ConflictException(release.refusal());
		});
	}

	private UUID foundInRelease(UUID orgId, UUID sourceId) {
		return releases.signedOffReleaseOf(orgId, sourceId).map(Releases.ReleaseRef::id).orElse(null);
	}

	private void requireNoAgentRun(UUID orgId, UUID taskId) {
		if (agentRuns.hasActiveRun(orgId, taskId)) {
			throw new ConflictException("An agent is working on this task.");
		}
	}

	private Task require(UUID orgId, UUID taskId) {
		return tasks.findByOrganizationIdAndId(orgId, taskId)
			.orElseThrow(() -> new NotFoundException("Task not found."));
	}

	private void requireWritableProject(UUID orgId, UUID projectId) {
		if (projects.requireStatus(orgId, projectId) == ProjectStatus.ARCHIVED) {
			throw new ConflictException("The project is archived.");
		}
	}

	private void requireMember(UUID orgId, UUID userId) {
		if (!orgTx.isMember(orgId, userId)) {
			throw new UnprocessableException("The assignee is not a member of this organization.");
		}
	}

	private static void rejectExplicitNull(Optional<?> value, String field) {
		if (value != null && value.isEmpty()) {
			throw new UnprocessableException(field + " cannot be null.");
		}
	}

	record NewTask(String title, String description, TaskStatus status, TaskPriority priority, UUID assigneeId,
			LocalDate dueDate, UUID responsibleJobRoleId, TaskType type, DefectSeverity severity,
			String stepsToReproduce, String expectedResult, String actualResult, UUID defectOfTaskId) {

		NewTask(String title, String description, TaskStatus status, TaskPriority priority, UUID assigneeId,
				LocalDate dueDate, UUID responsibleJobRoleId) {
			this(title, description, status, priority, assigneeId, dueDate, responsibleJobRoleId, TaskType.TASK, null,
					null, null, null, null);
		}

	}

	record TaskFilter(TaskStatus status, UUID assigneeId, TaskType type, DefectSeverity severity, Boolean open) {

		static TaskFilter of(TaskStatus status, UUID assigneeId) {
			return new TaskFilter(status, assigneeId, null, null, null);
		}

	}

	record DefectReport(String title, String description, DefectSeverity severity, String stepsToReproduce,
			String expectedResult, String actualResult) {
	}

	record TaskView(UUID id, UUID organizationId, UUID projectId, String title, String description, TaskStatus status,
			TaskPriority priority, UUID assigneeId, LocalDate dueDate, UUID responsibleJobRoleId, UUID createdBy,
			OffsetDateTime createdAt, OffsetDateTime updatedAt, long version, TaskType type, TestingMode testingMode,
			DefectSeverity severity, String stepsToReproduce, String expectedResult, String actualResult,
			UUID defectOfTaskId, UUID foundInReleaseId) {

		static TaskView from(Task task) {
			return new TaskView(task.getId(), task.getOrganizationId(), task.getProjectId(), task.getTitle(),
					task.getDescription(), task.getStatus(), task.getPriority(), task.getAssigneeId(),
					task.getDueDate(), task.getResponsibleJobRoleId(), task.getCreatedBy(), task.getCreatedAt(),
					task.getUpdatedAt(), task.getVersion(), task.getType(), task.getTestingMode(), task.getSeverity(),
					task.getStepsToReproduce(), task.getExpectedResult(), task.getActualResult(),
					task.getDefectOfTaskId(), task.getFoundInReleaseId());
		}

		/** From a row holding every column of brain.tasks. */
		static TaskView fromRow(java.sql.ResultSet row) throws java.sql.SQLException {
			String severity = row.getString("severity");
			return new TaskView(row.getObject("id", UUID.class), row.getObject("organization_id", UUID.class),
					row.getObject("project_id", UUID.class), row.getString("title"), row.getString("description"),
					TaskStatus.valueOf(row.getString("status")), TaskPriority.valueOf(row.getString("priority")),
					row.getObject("assignee_id", UUID.class), row.getObject("due_date", LocalDate.class),
					row.getObject("responsible_job_role_id", UUID.class), row.getObject("created_by", UUID.class),
					row.getObject("created_at", OffsetDateTime.class), row.getObject("updated_at", OffsetDateTime.class),
					row.getLong("version"), TaskType.valueOf(row.getString("task_type")),
					TestingMode.valueOf(row.getString("testing_mode")),
					severity == null ? null : DefectSeverity.valueOf(severity), row.getString("steps_to_reproduce"),
					row.getString("expected_result"), row.getString("actual_result"),
					row.getObject("defect_of_task_id", UUID.class), row.getObject("found_in_release_id", UUID.class));
		}

	}

}
