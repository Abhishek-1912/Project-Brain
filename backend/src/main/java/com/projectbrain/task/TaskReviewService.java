package com.projectbrain.task;

import java.sql.Types;
import java.util.HashMap;
import java.util.Map;
import java.util.Optional;
import java.util.Set;
import java.util.UUID;

import com.projectbrain.agent.api.AgentRunGuard;
import com.projectbrain.audit.api.AuditLog;
import com.projectbrain.delivery.api.PullRequestReviews;
import com.projectbrain.delivery.api.TaskDeliveredEvent;
import org.springframework.context.ApplicationEventPublisher;
import com.projectbrain.identity.api.CurrentUserProvider;
import com.projectbrain.organization.api.ApprovalSettings;
import com.projectbrain.organization.api.OrgTx;
import com.projectbrain.organization.api.Permission;
import com.projectbrain.project.api.ProjectLookup;
import com.projectbrain.project.api.ProjectStatus;
import com.projectbrain.quality.api.Releases;
import com.projectbrain.shared.web.ConflictException;
import com.projectbrain.shared.web.ForbiddenException;
import com.projectbrain.shared.web.NotFoundException;
import com.projectbrain.shared.web.UnprocessableException;
import com.projectbrain.task.TaskService.TaskView;
import com.projectbrain.team.api.ApprovalBasis;
import com.projectbrain.team.api.Approvers;
import com.projectbrain.team.api.ProjectTeamLookup;
import org.springframework.jdbc.core.simple.JdbcClient;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Propagation;
import org.springframework.transaction.annotation.Transactional;

@Service
class TaskReviewService {

	private static final Set<TaskStatus> SUBMITTABLE = Set.of(TaskStatus.BACKLOG, TaskStatus.TODO,
			TaskStatus.IN_PROGRESS);

	private final TaskRepository tasks;

	private final OrgTx orgTx;

	private final JdbcClient jdbc;

	private final ProjectLookup projects;

	private final ProjectTeamLookup team;

	private final ApprovalSettings approvalSettings;

	private final CurrentUserProvider currentUser;

	private final AuditLog auditLog;

	private final AgentRunGuard agentRuns;

	private final PullRequestReviews pullRequests;

	private final ApplicationEventPublisher events;

	private final TestingRules testing;

	private final Releases releases;

	TaskReviewService(TaskRepository tasks, OrgTx orgTx, JdbcClient jdbc, ProjectLookup projects,
			ProjectTeamLookup team, ApprovalSettings approvalSettings, CurrentUserProvider currentUser,
			AuditLog auditLog, AgentRunGuard agentRuns, PullRequestReviews pullRequests,
			ApplicationEventPublisher events, TestingRules testing, Releases releases) {
		this.releases = releases;
		this.testing = testing;
		this.events = events;
		this.pullRequests = pullRequests;
		this.agentRuns = agentRuns;
		this.tasks = tasks;
		this.orgTx = orgTx;
		this.jdbc = jdbc;
		this.projects = projects;
		this.team = team;
		this.approvalSettings = approvalSettings;
		this.currentUser = currentUser;
		this.auditLog = auditLog;
	}

	/** githubWarning is set when a rejection could not be posted on the task's pull request. */
	record ReviewOutcome(TaskView task, String githubWarning) {
	}

	TaskView apply(UUID orgId, UUID taskId, TaskReviewAction action, long version, String requestedComment) {
		return apply(orgId, taskId, action, version, requestedComment, null).task();
	}

	/**
	 * A task with an open pull request is approved at a commit: the head the reviewer saw must still be the pull
	 * request's head on GitHub. It then waits as APPROVED until the merge. A rejection is also posted on GitHub.
	 */
	ReviewOutcome apply(UUID orgId, UUID taskId, TaskReviewAction action, long version, String requestedComment,
			String headSha) {
		UUID actor = currentUser.get().id();
		Optional<String> liveHead = Optional.empty();
		if (action == TaskReviewAction.APPROVED) {
			orgTx.inOrg(orgId, Permission.EDIT_TASKS, () -> tasks.findByOrganizationIdAndId(orgId, taskId)
				.orElseThrow(() -> new NotFoundException("Task not found.")));
			liveHead = pullRequests.liveHead(orgId, taskId);
			if (liveHead.isPresent() && headSha == null) {
				throw new UnprocessableException("Approving a pull request needs the commit you reviewed.");
			}
			if (liveHead.isPresent() && !liveHead.get().equals(headSha)) {
				throw new ConflictException("The pull request changed. Look at the new commits and approve again.");
			}
		}
		String approvedSha = liveHead.orElse(null);
		TaskView view = save(orgId, taskId, action, version, clean(requestedComment), actor, approvedSha);
		if (approvedSha != null) {
			pullRequests.publishApproval(orgId, taskId, approvedSha);
		}
		else if (view.status() == TaskStatus.DONE && action == TaskReviewAction.APPROVED) {
			// A task without a pull request is delivered at approval, so Jira hears about it now.
			events.publishEvent(new TaskDeliveredEvent(orgId, taskId));
		}
		String warning = null;
		if (action == TaskReviewAction.REJECTED) {
			warning = pullRequests.publishRejection(orgId, taskId, displayName(orgId, actor), clean(requestedComment))
				.orElse(null);
		}
		return new ReviewOutcome(view, warning);
	}

	private String displayName(UUID orgId, UUID actor) {
		return orgTx.inOrg(orgId, Permission.VIEW, () -> jdbc
			.sql("SELECT display_name FROM brain.profiles WHERE id = :id")
			.param("id", actor)
			.query(String.class)
			.optional()
			.filter(name -> !name.isBlank())
			.orElse("a reviewer"));
	}

	private TaskView save(UUID orgId, UUID taskId, TaskReviewAction action, long version, String comment, UUID actor,
			String approvedSha) {
		return orgTx.inOrg(orgId, Permission.EDIT_TASKS, () -> {
			// Reopening holds the task first, so a release being signed off at the same time is seen.
			Task task = (action == TaskReviewAction.REOPENED ? tasks.lockByOrganizationIdAndId(orgId, taskId)
					: tasks.findByOrganizationIdAndId(orgId, taskId))
				.orElseThrow(() -> new NotFoundException("Task not found."));
			if (agentRuns.hasActiveRun(orgId, taskId)) {
				throw new ConflictException("An agent is working on this task.");
			}
			if (task.getResponsibleJobRoleId() == null) {
				throw new ConflictException("Set a responsible job role before using review actions.");
			}
			if (projects.requireStatus(orgId, task.getProjectId()) == ProjectStatus.ARCHIVED) {
				throw new ConflictException("The project is archived.");
			}
			if (task.getVersion() != version) {
				throw new ConflictException("The task was changed by someone else. Reload and try again.");
			}
			requireStatusFor(action, task.getStatus());
			if (action == TaskReviewAction.REOPENED) {
				releases.signedOffReleaseOf(orgId, taskId).ifPresent(release -> {
					throw new ConflictException(release.refusal());
				});
			}
			Decision decision = decide(orgId, task, action, actor);
			if (action == TaskReviewAction.REJECTED && comment == null) {
				throw new UnprocessableException("A rejection needs a comment.");
			}
			boolean needsTesting = testing.requiresTesting(orgId, task);
			if (action == TaskReviewAction.APPROVED && needsTesting && !testing.passedAt(orgId, task, approvedSha)) {
				throw new ConflictException("This work has not passed testing at this commit.");
			}
			boolean wasTesting = task.getStatus() == TaskStatus.IN_TESTING;
			boolean startsTesting = action == TaskReviewAction.SUBMITTED && needsTesting;
			task.setStatus(approvedSha != null ? TaskStatus.APPROVED
					: startsTesting ? TaskStatus.IN_TESTING : nextStatus(action));
			// Hibernate checks the version here, so concurrent decisions cannot both succeed.
			tasks.saveAndFlush(task);
			if (startsTesting) {
				testing.startTesting(orgId, task, actor, false);
			}
			if (wasTesting && action == TaskReviewAction.WITHDRAWN) {
				testing.cancel(orgId, taskId, actor);
			}
			long reviewedVersion = action == TaskReviewAction.SUBMITTED ? task.getVersion() : version;
			record(task, action, actor, reviewedVersion, decision, comment, null, approvedSha);
			if (approvedSha != null) {
				pullRequests.recordApproval(orgId, taskId, approvedSha);
			}
			audit(task, action, actor, reviewedVersion, decision);
			return TaskView.from(task);
		});
	}

	/** An agent's submission, recorded as the person who started the run. It decides nothing. */
	@Transactional(propagation = Propagation.MANDATORY)
	void submitFromAgent(UUID orgId, UUID taskId, UUID actor, UUID runId) {
		Task task = tasks.lockByOrganizationIdAndId(orgId, taskId)
			.orElseThrow(() -> new NotFoundException("Task not found."));
		if (task.getStatus() != TaskStatus.IN_PROGRESS || task.getResponsibleJobRoleId() == null) {
			throw new ConflictException("The task changed while the agent was working.");
		}
		boolean startsTesting = testing.requiresTesting(orgId, task);
		task.setStatus(startsTesting ? TaskStatus.IN_TESTING : TaskStatus.IN_REVIEW);
		tasks.saveAndFlush(task);
		if (startsTesting) {
			testing.startTesting(orgId, task, actor, false);
		}
		Decision none = new Decision(null, false);
		record(task, TaskReviewAction.SUBMITTED, actor, task.getVersion(), none, null, runId, null);
		audit(task, TaskReviewAction.SUBMITTED, actor, task.getVersion(), none);
	}

	private Decision decide(UUID orgId, Task task, TaskReviewAction action, UUID actor) {
		if (action != TaskReviewAction.APPROVED && action != TaskReviewAction.REJECTED) {
			return new Decision(null, false);
		}
		UUID submitter = latestSubmitter(orgId, task.getId());
		Approvers approvers = team.approvers(orgId, task.getProjectId(), task.getResponsibleJobRoleId(), submitter,
				approvalSettings.allowsSelfApproval(orgId));
		if (!approvers.userIds().contains(actor)) {
			throw new ForbiddenException("You are not an approver for this task.");
		}
		return new Decision(approvers.basis(), action == TaskReviewAction.APPROVED && actor.equals(submitter));
	}

	private UUID latestSubmitter(UUID orgId, UUID taskId) {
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

	private void record(Task task, TaskReviewAction action, UUID actor, long reviewedVersion, Decision decision,
			String comment, UUID agentRunId, String approvedSha) {
		jdbc.sql("""
				INSERT INTO brain.task_reviews
				    (id, organization_id, project_id, task_id, task_version, action, actor_id, job_role_id,
				     approval_basis, self_approved, comment, agent_run_id, approved_sha)
				VALUES (:id, :orgId, :projectId, :taskId, :taskVersion, :action, :actor, :jobRoleId,
				        :basis, :selfApproved, :comment, :agentRunId, :approvedSha)
				""")
			.param("id", UUID.randomUUID())
			.param("orgId", task.getOrganizationId())
			.param("projectId", task.getProjectId())
			.param("taskId", task.getId())
			.param("taskVersion", reviewedVersion)
			.param("action", action.name())
			.param("actor", actor)
			.param("jobRoleId", task.getResponsibleJobRoleId())
			.param("basis", decision.basis() == null ? null : decision.basis().name(), Types.VARCHAR)
			.param("selfApproved", decision.selfApproved())
			.param("comment", comment, Types.VARCHAR)
			.param("agentRunId", agentRunId, Types.OTHER)
			.param("approvedSha", approvedSha, Types.VARCHAR)
			.update();
	}

	private void audit(Task task, TaskReviewAction action, UUID actor, long reviewedVersion, Decision decision) {
		Map<String, Object> metadata = new HashMap<>();
		metadata.put("title", task.getTitle());
		metadata.put("projectId", task.getProjectId().toString());
		metadata.put("taskVersion", reviewedVersion);
		if (decision.basis() != null) {
			metadata.put("approvalBasis", decision.basis().name());
			metadata.put("selfApproved", decision.selfApproved());
		}
		auditLog.recordAs(actor, task.getOrganizationId(), "TASK_" + action.name(), "TASK", task.getId(), metadata);
	}

	private static void requireStatusFor(TaskReviewAction action, TaskStatus status) {
		boolean allowed = switch (action) {
			case SUBMITTED -> SUBMITTABLE.contains(status);
			case APPROVED, REJECTED -> status == TaskStatus.IN_REVIEW;
			case WITHDRAWN -> status == TaskStatus.IN_REVIEW || status == TaskStatus.IN_TESTING;
			case REOPENED -> status == TaskStatus.DONE;
			case STALE, TESTING_PASSED, TESTING_FAILED -> false;
		};
		if (!allowed) {
			throw new ConflictException("This review action is not available for the task's current status.");
		}
	}

	private static TaskStatus nextStatus(TaskReviewAction action) {
		return switch (action) {
			case SUBMITTED -> TaskStatus.IN_REVIEW;
			case APPROVED -> TaskStatus.DONE;
			case REJECTED, WITHDRAWN, REOPENED -> TaskStatus.IN_PROGRESS;
			case STALE -> TaskStatus.IN_REVIEW;
			case TESTING_PASSED -> TaskStatus.IN_REVIEW;
			case TESTING_FAILED -> TaskStatus.IN_PROGRESS;
		};
	}

	private static String clean(String comment) {
		if (comment == null || comment.isBlank()) {
			return null;
		}
		return comment.trim();
	}

	private record Decision(ApprovalBasis basis, boolean selfApproved) {
	}

}
