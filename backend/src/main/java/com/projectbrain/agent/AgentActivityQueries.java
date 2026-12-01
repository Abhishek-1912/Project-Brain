package com.projectbrain.agent;

import java.math.BigDecimal;
import java.time.OffsetDateTime;
import java.util.List;
import java.util.Map;
import java.util.UUID;

import com.projectbrain.organization.api.OrgTx;
import com.projectbrain.organization.api.Permission;
import com.projectbrain.task.api.TaskReader;
import com.projectbrain.task.api.TaskReader.TaskHeading;
import org.springframework.jdbc.core.simple.JdbcClient;
import org.springframework.stereotype.Component;

/**
 * Which agent is working on which task. It shows task and project names, and for coding runs the latest step summary
 * and the pull request link, and nothing else of their text: no reasons,
 * step arguments or contracts.
 */
@Component
class AgentActivityQueries {

	private static final int MAX_ROWS = 100;

	/** More than is shown, because runs of finished and deleted tasks are dropped afterwards. */
	private static final int MAX_CANDIDATES = 500;

	private final OrgTx orgTx;

	private final JdbcClient jdbc;

	private final TaskReader tasks;

	AgentActivityQueries(OrgTx orgTx, JdbcClient jdbc, TaskReader tasks) {
		this.orgTx = orgTx;
		this.jdbc = jdbc;
		this.tasks = tasks;
	}

	/**
	 * Every queued and running run, and a run waiting for input while it is its task's newest run and the task is not
	 * done. Newest first.
	 */
	List<ActivityRow> list(UUID orgId) {
		return orgTx.inOrg(orgId, Permission.VIEW, () -> {
			List<ActivityRow> runs = jdbc.sql("""
					SELECT r.id, d.id AS agent_id, d.name AS agent_name, r.task_id, r.project_id, p.name AS project_name,
					       r.status, s.step, s.kind, s.tool_name, s.summary, v.max_steps, r.cost_usd, r.input_tokens,
					       r.output_tokens, r.created_at, r.started_at, pr.url AS pull_request_url, r.run_mode
					FROM brain.ai_runs r
					JOIN brain.agent_definition_versions v
					    ON v.organization_id = r.organization_id AND v.id = r.agent_version_id
					JOIN brain.agent_definitions d ON d.organization_id = v.organization_id AND d.id = v.agent_id
					JOIN brain.projects p ON p.organization_id = r.organization_id AND p.id = r.project_id
					LEFT JOIN LATERAL (
					    SELECT step, kind, tool_name, summary FROM brain.agent_run_steps
					    WHERE organization_id = r.organization_id AND ai_run_id = r.id
					    ORDER BY step DESC LIMIT 1
					) s ON true
					LEFT JOIN brain.task_pull_requests pr ON pr.organization_id = r.organization_id
					    AND pr.task_id = r.task_id AND pr.state = 'OPEN'
					WHERE r.organization_id = :orgId AND r.run_type = 'AGENT'
					  AND (r.status IN ('QUEUED', 'RUNNING')
					    OR (r.status = 'NEEDS_INPUT' AND NOT EXISTS (
					        SELECT 1 FROM brain.ai_runs later
					        WHERE later.organization_id = r.organization_id AND later.task_id = r.task_id
					          AND later.run_type = 'AGENT' AND later.created_at > r.created_at)))
					ORDER BY r.created_at DESC, r.id
					LIMIT %d
					""".formatted(MAX_CANDIDATES))
				.param("orgId", orgId)
				.query((row, rowNumber) -> {
					Integer step = row.getObject("step", Integer.class);
					return new ActivityRow(row.getObject("id", UUID.class), row.getObject("agent_id", UUID.class),
							row.getString("agent_name"), row.getObject("task_id", UUID.class), null,
							row.getObject("project_id", UUID.class), row.getString("project_name"),
							row.getString("status"),
							step == null ? null
									: new CurrentStep(step, row.getString("kind"), row.getString("tool_name"),
											row.getString("summary")),
							row.getInt("max_steps"), row.getBigDecimal("cost_usd"), row.getInt("input_tokens"),
							row.getInt("output_tokens"), row.getObject("created_at", OffsetDateTime.class),
							row.getObject("started_at", OffsetDateTime.class), row.getString("pull_request_url"), row.getString("run_mode"));
				})
				.list();
			Map<UUID, TaskHeading> headings = tasks.headings(orgId, runs.stream().map(ActivityRow::taskId).toList());
			return runs.stream()
				.filter(run -> headings.containsKey(run.taskId()))
				.filter(run -> !("NEEDS_INPUT".equals(run.status())
						&& "DONE".equals(headings.get(run.taskId()).status())))
				.map(run -> run.titled(headings.get(run.taskId()).title()))
				.limit(MAX_ROWS)
				.toList();
		});
	}

	/** summary is set for coding steps: a fact-based line such as "wrote src/a.ts", shown to those who see the project. */
	record CurrentStep(int step, String kind, String toolName, String summary) {
	}

	record ActivityRow(UUID runId, UUID agentId, String agentName, UUID taskId, String taskTitle, UUID projectId,
			String projectName, String status, CurrentStep currentStep, int maxSteps, BigDecimal costUsd,
			int inputTokens, int outputTokens, OffsetDateTime createdAt, OffsetDateTime startedAt,
			String pullRequestUrl, String mode) {

		ActivityRow titled(String title) {
			return new ActivityRow(runId, agentId, agentName, taskId, title, projectId, projectName, status,
					currentStep, maxSteps, costUsd, inputTokens, outputTokens, createdAt, startedAt, pullRequestUrl, mode);
		}

	}

}
