package com.projectbrain.task;

import java.sql.ResultSet;
import java.sql.SQLException;
import java.time.LocalDate;
import java.time.OffsetDateTime;
import java.util.List;
import java.util.Optional;
import java.util.UUID;

import com.projectbrain.identity.api.CurrentUserProvider;
import com.projectbrain.organization.api.ApprovalSettings;
import com.projectbrain.organization.api.OrgTx;
import com.projectbrain.organization.api.Permission;
import com.projectbrain.shared.web.NotFoundException;
import com.projectbrain.shared.web.PageParams;
import com.projectbrain.shared.web.PageResponse;
import com.projectbrain.task.TaskService.TaskView;
import com.projectbrain.team.api.ApprovalBasis;
import com.projectbrain.team.api.JobRoleLookup;
import org.springframework.jdbc.core.simple.JdbcClient;
import org.springframework.stereotype.Service;

@Service
class TaskReviewQueryService {

	/**
	 * Applies the same eligibility rules as ApproverPolicy, so a queue can paginate in SQL. The placeholders are the job
	 * role that decides and the status of the tasks waiting.
	 */
	private static final String QUEUE = """
			WITH latest AS (
			    SELECT DISTINCT ON (task_id) task_id, actor_id AS submitter, created_at AS submitted_at, agent_run_id
			    FROM brain.task_reviews
			    WHERE organization_id = :orgId AND action = 'SUBMITTED'
			    ORDER BY task_id, task_version DESC, created_at DESC, id DESC
			), queue AS (
			    SELECT t.*, p.name AS project_name, r.name AS job_role_name, l.submitter, l.submitted_at,
			        l.agent_run_id,
			        EXISTS (
			            SELECT 1 FROM brain.project_job_roles a
			            JOIN brain.organization_members m
			              ON m.organization_id = a.organization_id AND m.user_id = a.user_id
			            WHERE a.organization_id = t.organization_id AND a.project_id = t.project_id
			              AND a.job_role_id = %1$s
			              AND m.role IN ('OWNER', 'ADMIN', 'MEMBER')
			              AND (:allowSelf OR a.user_id <> l.submitter)
			        ) AS has_eligible_holder,
			        EXISTS (
			            SELECT 1 FROM brain.project_job_roles a
			            JOIN brain.organization_members m
			              ON m.organization_id = a.organization_id AND m.user_id = a.user_id
			            WHERE a.organization_id = t.organization_id AND a.project_id = t.project_id
			              AND a.job_role_id = %1$s
			              AND m.role IN ('OWNER', 'ADMIN', 'MEMBER')
			              AND a.user_id = :me
			        ) AS me_holder
			    FROM brain.tasks t
			    JOIN latest l ON l.task_id = t.id
			    JOIN brain.projects p ON p.organization_id = t.organization_id AND p.id = t.project_id
			    JOIN brain.job_roles r ON r.organization_id = t.organization_id AND r.id = t.responsible_job_role_id
			    WHERE t.organization_id = :orgId AND t.status = '%2$s' AND p.status = 'ACTIVE'
			), mine AS (
			    SELECT q.*
			    FROM queue q
			    WHERE (:allowSelf OR q.submitter <> :me)
			      AND ((q.has_eligible_holder AND q.me_holder) OR (NOT q.has_eligible_holder AND :isOwner))
			)
			""";

	private static final String MY_QUEUE = QUEUE.formatted("t.responsible_job_role_id", "IN_REVIEW");

	/** Testing is signed off by the QA job role, whatever the task's own role. */
	private static final String TESTING_QUEUE = QUEUE.formatted(":qaRole", "IN_TESTING");

	/** The agent behind a submission, when a run made it. The placeholder is the alias holding agent_run_id. */
	private static final String AGENT_JOIN = """
			LEFT JOIN brain.ai_runs ar ON ar.organization_id = %1$s.organization_id AND ar.id = %1$s.agent_run_id
			LEFT JOIN brain.agent_definition_versions av
			    ON av.organization_id = ar.organization_id AND av.id = ar.agent_version_id
			LEFT JOIN brain.agent_definitions ad ON ad.organization_id = av.organization_id AND ad.id = av.agent_id
			""";

	private final OrgTx orgTx;

	private final JdbcClient jdbc;

	private final ApprovalSettings approvalSettings;

	private final CurrentUserProvider currentUser;

	private final JobRoleLookup jobRoles;

	TaskReviewQueryService(OrgTx orgTx, JdbcClient jdbc, ApprovalSettings approvalSettings,
			CurrentUserProvider currentUser, JobRoleLookup jobRoles) {
		this.jobRoles = jobRoles;
		this.orgTx = orgTx;
		this.jdbc = jdbc;
		this.approvalSettings = approvalSettings;
		this.currentUser = currentUser;
	}

	PageResponse<ReviewQueueItem> myQueue(UUID orgId, PageParams paging) {
		UUID me = currentUser.get().id();
		return orgTx.inOrg(orgId, Permission.VIEW, () -> {
			boolean allowSelf = approvalSettings.allowsSelfApproval(orgId);
			boolean isOwner = isOwner(orgId, me);
			long total = jdbc.sql(MY_QUEUE + "SELECT count(*) FROM mine")
				.param("orgId", orgId)
				.param("me", me)
				.param("allowSelf", allowSelf)
				.param("isOwner", isOwner)
				.query(Long.class)
				.single();
			List<ReviewQueueItem> items = jdbc.sql(MY_QUEUE + """
					SELECT mine.*, COALESCE(s.display_name, s.email) AS submitter_name,
					       ar.provider AS agent_provider, ar.model AS agent_model, ad.name AS agent_name
					FROM mine
					LEFT JOIN brain.profiles s ON s.id = mine.submitter
					""" + AGENT_JOIN.formatted("mine") + """
					ORDER BY mine.submitted_at, mine.id
					LIMIT :limit OFFSET :offset
					""")
				.param("orgId", orgId)
				.param("me", me)
				.param("allowSelf", allowSelf)
				.param("isOwner", isOwner)
				.param("limit", paging.size())
				.param("offset", paging.offset())
				.query((row, rowNumber) -> {
					TaskView task = TaskView.fromRow(row);
					UUID submitter = row.getObject("submitter", UUID.class);
					ApprovalBasis basis = row.getBoolean("has_eligible_holder") ? ApprovalBasis.ROLE_HOLDER
							: ApprovalBasis.OWNER_FALLBACK;
					return new ReviewQueueItem(task, row.getString("project_name"), row.getString("job_role_name"),
							submitter, row.getString("submitter_name"),
							row.getObject("submitted_at", OffsetDateTime.class), basis, me.equals(submitter),
							agentRun(row));
				})
				.list();
			return new PageResponse<>(items, paging.page(), paging.size(), total);
		});
	}

	/** Tasks in testing whose results this person may sign off, oldest submission first. */
	PageResponse<TestingQueueItem> testingQueue(UUID orgId, PageParams paging) {
		UUID me = currentUser.get().id();
		return orgTx.inOrg(orgId, Permission.VIEW, () -> {
			Optional<UUID> qaRole = jobRoles.findActiveByName(orgId, "QA");
			if (qaRole.isEmpty()) {
				return new PageResponse<TestingQueueItem>(List.of(), paging.page(), paging.size(), 0);
			}
			boolean allowSelf = approvalSettings.allowsSelfApproval(orgId);
			boolean isOwner = isOwner(orgId, me);
			long total = jdbc.sql(TESTING_QUEUE + "SELECT count(*) FROM mine")
				.param("orgId", orgId)
				.param("me", me)
				.param("allowSelf", allowSelf)
				.param("isOwner", isOwner)
				.param("qaRole", qaRole.get())
				.query(Long.class)
				.single();
			List<TestingQueueItem> items = jdbc.sql(TESTING_QUEUE + """
					SELECT mine.*, COALESCE(s.display_name, s.email) AS submitter_name,
					       (SELECT max(round_number) FROM brain.test_rounds tr
					        WHERE tr.organization_id = mine.organization_id AND tr.task_id = mine.id) AS round_number
					FROM mine
					LEFT JOIN brain.profiles s ON s.id = mine.submitter
					ORDER BY mine.submitted_at, mine.id
					LIMIT :limit OFFSET :offset
					""")
				.param("orgId", orgId)
				.param("me", me)
				.param("allowSelf", allowSelf)
				.param("isOwner", isOwner)
				.param("qaRole", qaRole.get())
				.param("limit", paging.size())
				.param("offset", paging.offset())
				.query((row, rowNumber) -> new TestingQueueItem(TaskView.fromRow(row), row.getString("project_name"),
						row.getString("submitter_name"), row.getObject("submitted_at", OffsetDateTime.class),
						row.getInt("round_number")))
				.list();
			return new PageResponse<>(items, paging.page(), paging.size(), total);
		});
	}

	private boolean isOwner(UUID orgId, UUID userId) {
		return jdbc.sql("""
				SELECT role = 'OWNER' FROM brain.organization_members
				WHERE organization_id = :orgId AND user_id = :userId
				""")
			.param("orgId", orgId)
			.param("userId", userId)
			.query(Boolean.class)
			.single();
	}

	PageResponse<ReviewEntry> history(UUID orgId, UUID taskId, PageParams paging) {
		return orgTx.inOrg(orgId, Permission.VIEW, () -> {
			boolean exists = jdbc.sql("""
					SELECT EXISTS (SELECT 1 FROM brain.tasks WHERE organization_id = :orgId AND id = :taskId)
					""")
				.param("orgId", orgId)
				.param("taskId", taskId)
				.query(Boolean.class)
				.single();
			if (!exists) {
				throw new NotFoundException("Task not found.");
			}
			long total = jdbc.sql("""
					SELECT count(*) FROM brain.task_reviews WHERE organization_id = :orgId AND task_id = :taskId
					""")
				.param("orgId", orgId)
				.param("taskId", taskId)
				.query(Long.class)
				.single();
			List<ReviewEntry> items = jdbc.sql("""
					SELECT v.id, v.task_id, v.task_version, v.action, v.actor_id, v.job_role_id, v.approval_basis,
					       v.self_approved, v.comment, v.created_at, r.name AS job_role_name,
					       COALESCE(p.display_name, p.email) AS actor_name, v.agent_run_id,
					       ar.provider AS agent_provider, ar.model AS agent_model, ad.name AS agent_name
					FROM brain.task_reviews v
					JOIN brain.job_roles r ON r.organization_id = v.organization_id AND r.id = v.job_role_id
					LEFT JOIN brain.profiles p ON p.id = v.actor_id
					""" + AGENT_JOIN.formatted("v") + """
					WHERE v.organization_id = :orgId AND v.task_id = :taskId
					ORDER BY v.created_at DESC, v.id DESC
					LIMIT :limit OFFSET :offset
					""")
				.param("orgId", orgId)
				.param("taskId", taskId)
				.param("limit", paging.size())
				.param("offset", paging.offset())
				.query((row, rowNumber) -> {
					String basis = row.getString("approval_basis");
					return new ReviewEntry(row.getObject("id", UUID.class), row.getObject("task_id", UUID.class),
							row.getLong("task_version"), TaskReviewAction.valueOf(row.getString("action")),
							row.getObject("actor_id", UUID.class), row.getString("actor_name"),
							row.getObject("job_role_id", UUID.class), row.getString("job_role_name"),
							basis == null ? null : ApprovalBasis.valueOf(basis), row.getBoolean("self_approved"),
							row.getString("comment"), row.getObject("created_at", OffsetDateTime.class), agentRun(row));
				})
				.list();
			return new PageResponse<>(items, paging.page(), paging.size(), total);
		});
	}

	private static AgentRunSummary agentRun(ResultSet row) throws SQLException {
		UUID runId = row.getObject("agent_run_id", UUID.class);
		return runId == null ? null : new AgentRunSummary(runId, row.getString("agent_name"),
				row.getString("agent_provider"), row.getString("agent_model"));
	}

	record AgentRunSummary(UUID runId, String agentName, String provider, String model) {
	}

	record ReviewQueueItem(TaskView task, String projectName, String jobRoleName, UUID submittedBy,
			String submittedByName, OffsetDateTime submittedAt, ApprovalBasis approvalBasis, boolean selfApproval,
			AgentRunSummary agentRun) {
	}

	record ReviewEntry(UUID id, UUID taskId, long taskVersion, TaskReviewAction action, UUID actorId, String actorName,
			UUID jobRoleId, String jobRoleName, ApprovalBasis approvalBasis, boolean selfApproved, String comment,
			OffsetDateTime createdAt, AgentRunSummary agentRun) {
	}

	record TestingQueueItem(TaskView task, String projectName, String submittedByName, OffsetDateTime submittedAt,
			int roundNumber) {
	}

}
