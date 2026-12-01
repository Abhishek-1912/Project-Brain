package com.projectbrain.agent;

import java.math.BigDecimal;
import java.sql.ResultSet;
import java.sql.SQLException;
import java.sql.Types;
import java.time.OffsetDateTime;
import java.util.List;
import java.util.Optional;
import java.util.Set;
import java.util.UUID;

import com.projectbrain.agent.AgentAiClient.Step;
import com.projectbrain.agent.AgentAiClient.Usage;
import com.projectbrain.agent.api.AgentRunGuard;
import com.projectbrain.agent.api.ModelInfo;
import com.projectbrain.agent.api.ModelPricing;
import com.projectbrain.task.api.TaskContract;
import org.springframework.jdbc.core.simple.JdbcClient;
import org.springframework.stereotype.Component;
import tools.jackson.databind.JsonNode;
import tools.jackson.databind.json.JsonMapper;

/** Agent runs and contract drafts in ai_runs. Every method must run inside an organization transaction. */
@Component
class AgentRunStore implements AgentRunGuard {

	private static final String SELECT = """
			SELECT r.id, r.task_id, d.id AS agent_id, d.name AS agent_name, v.version AS agent_version,
			       r.contract_version, r.status, r.error_code, r.reason, r.provider, r.model, r.input_tokens,
			       r.output_tokens, r.cost_usd, r.steps_used, r.created_at, r.finished_at, r.run_mode
			FROM brain.ai_runs r
			JOIN brain.agent_definition_versions v ON v.organization_id = r.organization_id AND v.id = r.agent_version_id
			JOIN brain.agent_definitions d ON d.organization_id = v.organization_id AND d.id = v.agent_id
			WHERE r.organization_id = :orgId AND r.run_type = 'AGENT'
			""";

	private static final Set<String> STEP_KINDS = Set.of("MODEL", "TOOL", "FILE_WRITE", "FILE_DELETE", "COMMAND",
			"COMMIT", "CHECK");

	private static final String GITHUB = "https://github.com/";

	private static final Set<String> STEP_OUTCOMES = Set.of("OK", "ERROR", "DENIED");

	private final JdbcClient jdbc;

	private final ModelPricing pricing;

	private final JsonMapper json;

	AgentRunStore(JdbcClient jdbc, ModelPricing pricing, JsonMapper json) {
		this.jdbc = jdbc;
		this.pricing = pricing;
		this.json = json;
	}

	@Override
	public boolean hasActiveRun(UUID orgId, UUID taskId) {
		return jdbc.sql("""
				SELECT EXISTS (
				    SELECT 1 FROM brain.ai_runs
				    WHERE organization_id = :orgId AND task_id = :taskId AND run_type = 'AGENT'
				      AND status IN ('QUEUED', 'RUNNING')
				)
				""")
			.param("orgId", orgId)
			.param("taskId", taskId)
			.query(Boolean.class)
			.single();
	}

	void insert(NewRun run) {
		jdbc.sql("""
				INSERT INTO brain.ai_runs (id, organization_id, project_id, run_type, requested_by, task_id,
				    agent_version_id, contract_version, previous_task_status, provider, model)
				VALUES (:id, :orgId, :projectId, 'AGENT', :actor, :taskId, :versionId, :contractVersion, :previous,
				        :provider, :model)
				""")
			.param("id", run.id())
			.param("orgId", run.orgId())
			.param("projectId", run.projectId())
			.param("actor", run.requestedBy())
			.param("taskId", run.taskId())
			.param("versionId", run.agentVersionId())
			.param("contractVersion", run.contractVersion())
			.param("previous", run.previousTaskStatus())
			.param("provider", run.provider())
			.param("model", run.model())
			.update();
	}

	void setMode(UUID orgId, UUID runId, String mode) {
		jdbc.sql("UPDATE brain.ai_runs SET run_mode = :mode WHERE organization_id = :orgId AND id = :id")
			.param("orgId", orgId)
			.param("id", runId)
			.param("mode", mode)
			.update();
	}

	boolean isQa(UUID orgId, UUID runId) {
		return jdbc.sql("SELECT run_mode = 'QA' FROM brain.ai_runs WHERE organization_id = :orgId AND id = :id")
			.param("orgId", orgId)
			.param("id", runId)
			.query(Boolean.class)
			.optional()
			.orElse(false);
	}

	boolean markRunning(UUID orgId, UUID runId) {
		return jdbc.sql("""
				UPDATE brain.ai_runs SET status = 'RUNNING', started_at = now()
				WHERE organization_id = :orgId AND id = :id AND status = 'QUEUED'
				""")
			.param("orgId", orgId)
			.param("id", runId)
			.update() == 1;
	}

	/** Holds the run until the transaction ends. Empty once it has finished. */
	Optional<ActiveRun> lockActive(UUID orgId, UUID runId) {
		return jdbc.sql("""
				SELECT task_id, previous_task_status, requested_by FROM brain.ai_runs
				WHERE organization_id = :orgId AND id = :id AND run_type = 'AGENT' AND status IN ('QUEUED', 'RUNNING')
				FOR UPDATE
				""")
			.param("orgId", orgId)
			.param("id", runId)
			.query((row, rowNumber) -> new ActiveRun(row.getObject("task_id", UUID.class),
					row.getString("previous_task_status"), row.getObject("requested_by", UUID.class)))
			.optional();
	}

	/**
	 * A step number already recorded is left as it is. A step the database would refuse is skipped, so a faulty report
	 * can never stop a run from finishing.
	 */
	void insertStep(UUID orgId, UUID runId, Step step) {
		if (step.step() < 1 || !STEP_KINDS.contains(step.kind()) || !STEP_OUTCOMES.contains(step.outcome())) {
			return;
		}
		jdbc.sql("""
				INSERT INTO brain.agent_run_steps (id, organization_id, ai_run_id, step, kind, tool_name,
				    argument_summary, input_tokens, output_tokens, duration_ms, outcome, summary, link)
				VALUES (:id, :orgId, :runId, :step, :kind, :toolName, :argumentSummary, :input, :output, :duration,
				        :outcome, :summary, :link)
				ON CONFLICT (organization_id, ai_run_id, step) DO NOTHING
				""")
			.param("id", UUID.randomUUID())
			.param("orgId", orgId)
			.param("runId", runId)
			.param("step", step.step())
			.param("kind", step.kind())
			.param("toolName", cut(step.toolName(), 100), Types.VARCHAR)
			.param("argumentSummary", cut(step.argumentSummary(), 300), Types.VARCHAR)
			.param("summary", cut(step.summary(), 300), Types.VARCHAR)
			.param("link", step.link() != null && step.link().startsWith(GITHUB) && step.link().length() <= 500
					? step.link() : null, Types.VARCHAR)
			.param("input", Math.max(0, step.inputTokens()))
			.param("output", Math.max(0, step.outputTokens()))
			.param("duration", Math.max(0, step.durationMs()))
			.param("outcome", step.outcome())
			.update();
	}

	/** Sets the run's totals so far and prices them. Totals only grow, so a late or partial report cannot lower them. */
	void recordUsage(UUID orgId, UUID runId, Usage usage) {
		Totals totals = jdbc.sql("""
				UPDATE brain.ai_runs
				SET provider = :provider, model = :model, prompt_version = :promptVersion,
				    input_tokens = GREATEST(input_tokens, :input), output_tokens = GREATEST(output_tokens, :output),
				    steps_used = (SELECT count(*) FROM brain.agent_run_steps s
				                  WHERE s.organization_id = :orgId AND s.ai_run_id = :id)
				WHERE organization_id = :orgId AND id = :id
				RETURNING input_tokens, output_tokens
				""")
			.param("provider", usage.provider())
			.param("model", usage.model())
			.param("promptVersion", usage.promptVersion())
			.param("input", Math.max(0, usage.inputTokens()))
			.param("output", Math.max(0, usage.outputTokens()))
			.param("orgId", orgId)
			.param("id", runId)
			.query((row, rowNumber) -> new Totals(row.getInt("input_tokens"), row.getInt("output_tokens")))
			.single();
		price(orgId, runId, usage.provider(), usage.model(), totals.input(), totals.output());
	}

	/** Counts the run's saved steps and notes that its worker is alive. */
	void touch(UUID orgId, UUID runId) {
		jdbc.sql("""
				UPDATE brain.ai_runs SET last_heartbeat_at = now(),
				    steps_used = (SELECT count(*) FROM brain.agent_run_steps s
				                  WHERE s.organization_id = :orgId AND s.ai_run_id = :id)
				WHERE organization_id = :orgId AND id = :id
				""")
			.param("orgId", orgId)
			.param("id", runId)
			.update();
	}

	void finish(UUID orgId, UUID runId, String status, String errorCode, String reason) {
		jdbc.sql("""
				UPDATE brain.ai_runs
				SET status = :status, error_code = :errorCode, reason = :reason, finished_at = now(),
				    worker_seconds = CASE WHEN worker_handle IS NOT NULL AND started_at IS NOT NULL
				        THEN GREATEST(0, extract(epoch FROM now() - started_at))::integer ELSE worker_seconds END,
				    steps_used = (SELECT count(*) FROM brain.agent_run_steps s
				                  WHERE s.organization_id = :orgId AND s.ai_run_id = :id)
				WHERE organization_id = :orgId AND id = :id AND status IN ('QUEUED', 'RUNNING')
				""")
			.param("status", status)
			.param("errorCode", errorCode, Types.VARCHAR)
			.param("reason", cut(reason, 1000), Types.VARCHAR)
			.param("orgId", orgId)
			.param("id", runId)
			.update();
	}

	Optional<Spent> spent(UUID orgId, UUID runId) {
		return jdbc.sql("""
				SELECT input_tokens, output_tokens, cost_usd FROM brain.ai_runs
				WHERE organization_id = :orgId AND id = :id
				""")
			.param("orgId", orgId)
			.param("id", runId)
			.query((row, rowNumber) -> new Spent(row.getInt("input_tokens") + row.getInt("output_tokens"),
					row.getBigDecimal("cost_usd")))
			.optional();
	}

	Target target(UUID orgId, UUID runId) {
		return jdbc.sql("""
				SELECT project_id, contract_version FROM brain.ai_runs
				WHERE organization_id = :orgId AND id = :id
				""")
			.param("orgId", orgId)
			.param("id", runId)
			.query((row, rowNumber) -> new Target(row.getObject("project_id", UUID.class),
					row.getInt("contract_version")))
			.single();
	}

	boolean isRunning(UUID orgId, UUID runId) {
		return jdbc.sql("SELECT status = 'RUNNING' FROM brain.ai_runs WHERE organization_id = :orgId AND id = :id")
			.param("orgId", orgId)
			.param("id", runId)
			.query(Boolean.class)
			.single();
	}

	java.util.Optional<com.projectbrain.agent.api.CodingRunSupport.ActiveRun> activeForTask(UUID orgId, UUID taskId) {
		return jdbc.sql("""
				SELECT id, requested_by FROM brain.ai_runs
				WHERE organization_id = :orgId AND task_id = :taskId AND run_type = 'AGENT'
				  AND status IN ('QUEUED', 'RUNNING')
				""")
			.param("orgId", orgId)
			.param("taskId", taskId)
			.query((row, n) -> new com.projectbrain.agent.api.CodingRunSupport.ActiveRun(row.getObject("id", UUID.class),
					row.getObject("requested_by", UUID.class)))
			.optional();
	}

	java.util.Optional<UUID> lastRequester(UUID orgId, UUID taskId) {
		return jdbc.sql("""
				SELECT requested_by FROM brain.ai_runs
				WHERE organization_id = :orgId AND task_id = :taskId AND run_type = 'AGENT'
				ORDER BY created_at DESC, id LIMIT 1
				""")
			.param("orgId", orgId)
			.param("taskId", taskId)
			.query(UUID.class)
			.optional();
	}

	void attachWorker(UUID orgId, UUID runId, String handle) {
		jdbc.sql("UPDATE brain.ai_runs SET worker_handle = :handle WHERE organization_id = :orgId AND id = :id")
			.param("handle", handle)
			.param("orgId", orgId)
			.param("id", runId)
			.update();
	}

	record TokenTotals(int input, int output) {
	}

	TokenTotals tokens(UUID orgId, UUID runId) {
		return jdbc.sql("SELECT input_tokens, output_tokens FROM brain.ai_runs WHERE organization_id = :orgId AND id = :id")
			.param("orgId", orgId)
			.param("id", runId)
			.query((row, n) -> new TokenTotals(row.getInt("input_tokens"), row.getInt("output_tokens")))
			.single();
	}

	UUID agentVersionId(UUID orgId, UUID runId) {
		return jdbc.sql("SELECT agent_version_id FROM brain.ai_runs WHERE organization_id = :orgId AND id = :id")
			.param("orgId", orgId)
			.param("id", runId)
			.query(UUID.class)
			.single();
	}

	void insertSubmission(UUID orgId, UUID runId, UUID projectId, UUID taskId, TaskContract contract,
			JsonNode content, List<SubmissionChecks.CheckResult> checks) {
		jdbc.sql("""
				INSERT INTO brain.agent_submissions (id, organization_id, project_id, task_id, ai_run_id,
				    contract_version, output_kind, content, criteria_report, check_results)
				VALUES (:id, :orgId, :projectId, :taskId, :runId, :contractVersion, :outputKind,
				        CAST(:content AS jsonb), CAST(:criteria AS jsonb), CAST(:checks AS jsonb))
				""")
			.param("id", UUID.randomUUID())
			.param("orgId", orgId)
			.param("projectId", projectId)
			.param("taskId", taskId)
			.param("runId", runId)
			.param("contractVersion", contract.version())
			.param("outputKind", contract.outputKind())
			.param("content", json.writeValueAsString(content))
			.param("criteria", content.has("criteria") ? json.writeValueAsString(content.get("criteria")) : "[]")
			.param("checks", json.writeValueAsString(checks))
			.update();
	}

	/** Newest first, without steps or submissions. */
	List<RunView> forTask(UUID orgId, UUID taskId) {
		return jdbc.sql(SELECT + " AND r.task_id = :taskId ORDER BY r.created_at DESC, r.id LIMIT 20")
			.param("orgId", orgId)
			.param("taskId", taskId)
			.query((row, rowNumber) -> view(row, List.of(), null))
			.list();
	}

	Optional<RunView> find(UUID orgId, UUID runId) {
		List<Step> steps = jdbc.sql("""
				SELECT step, kind, tool_name, argument_summary, input_tokens, output_tokens, duration_ms, outcome,
				    summary, link
				FROM brain.agent_run_steps
				WHERE organization_id = :orgId AND ai_run_id = :runId
				ORDER BY step
				""")
			.param("orgId", orgId)
			.param("runId", runId)
			.query((row, rowNumber) -> new Step(row.getInt("step"), row.getString("kind"), row.getString("tool_name"),
					row.getString("argument_summary"), row.getInt("input_tokens"), row.getInt("output_tokens"),
					row.getInt("duration_ms"), row.getString("outcome"), row.getString("summary"), row.getString("link")))
			.list();
		Optional<SubmissionView> submission = jdbc.sql("""
				SELECT output_kind, contract_version, content::text AS content, criteria_report::text AS criteria,
				       check_results::text AS checks
				FROM brain.agent_submissions
				WHERE organization_id = :orgId AND ai_run_id = :runId
				""")
			.param("orgId", orgId)
			.param("runId", runId)
			.query((row, rowNumber) -> new SubmissionView(row.getString("output_kind"), row.getInt("contract_version"),
					json.readTree(row.getString("content")), json.readTree(row.getString("criteria")),
					json.readTree(row.getString("checks"))))
			.optional();
		return jdbc.sql(SELECT + " AND r.id = :id")
			.param("orgId", orgId)
			.param("id", runId)
			.query((row, rowNumber) -> view(row, steps, submission.orElse(null)))
			.optional();
	}

	/** A contract draft is a single synchronous call, recorded as a run so that its cost counts. */
	void insertDraft(UUID id, UUID orgId, UUID projectId, UUID taskId, UUID actor, String provider, String model) {
		jdbc.sql("""
				INSERT INTO brain.ai_runs (id, organization_id, project_id, run_type, status, requested_by, task_id,
				    provider, model, started_at)
				VALUES (:id, :orgId, :projectId, 'CONTRACT_DRAFT', 'RUNNING', :actor, :taskId, :provider, :model, now())
				""")
			.param("id", id)
			.param("orgId", orgId)
			.param("projectId", projectId)
			.param("actor", actor)
			.param("taskId", taskId)
			.param("provider", provider)
			.param("model", model)
			.update();
	}

	/** A single model call for release notes, which belongs to a project and no task. Finished like a draft. */
	void insertReleaseNotes(UUID id, UUID orgId, UUID projectId, UUID actor, String provider, String model) {
		jdbc.sql("""
				INSERT INTO brain.ai_runs (id, organization_id, project_id, run_type, status, requested_by, provider, model,
				    started_at)
				VALUES (:id, :orgId, :projectId, 'RELEASE_NOTES', 'RUNNING', :actor, :provider, :model, now())
				""")
			.param("id", id)
			.param("orgId", orgId)
			.param("projectId", projectId)
			.param("actor", actor)
			.param("provider", provider)
			.param("model", model)
			.update();
	}

	/** errorCode is null for a successful draft. usage is null when the AI service reported none. */
	void finishDraft(UUID orgId, UUID runId, String errorCode, Usage usage) {
		int finished = jdbc.sql("""
				UPDATE brain.ai_runs
				SET status = :status, error_code = :errorCode, finished_at = now()
				WHERE organization_id = :orgId AND id = :id AND status = 'RUNNING'
				""")
			.param("status", errorCode == null ? "SUCCEEDED" : "FAILED")
			.param("errorCode", errorCode, Types.VARCHAR)
			.param("orgId", orgId)
			.param("id", runId)
			.update();
		if (finished == 1 && usage != null) {
			recordUsage(orgId, runId, usage);
		}
	}

	private void price(UUID orgId, UUID runId, String provider, String model, int input, int output) {
		jdbc.sql("""
				UPDATE brain.ai_runs SET cost_usd = :cost, billing_tier = :billingTier
				WHERE organization_id = :orgId AND id = :id
				""")
			.param("cost", pricing.cost(provider, model, input, output))
			.param("billingTier", pricing.find(provider, model)
				.map(ModelInfo::billingTier)
				.orElse(ModelInfo.BillingTier.FREE)
				.name())
			.param("orgId", orgId)
			.param("id", runId)
			.update();
	}

	private static RunView view(ResultSet row, List<Step> steps, SubmissionView submission) throws SQLException {
		return new RunView(row.getObject("id", UUID.class), row.getObject("task_id", UUID.class),
				row.getObject("agent_id", UUID.class), row.getString("agent_name"), row.getInt("agent_version"),
				row.getInt("contract_version"), row.getString("status"), row.getString("error_code"),
				row.getString("reason"), row.getString("provider"), row.getString("model"),
				row.getInt("input_tokens"), row.getInt("output_tokens"), row.getBigDecimal("cost_usd"),
				row.getInt("steps_used"), steps, submission, row.getObject("created_at", OffsetDateTime.class),
				row.getObject("finished_at", OffsetDateTime.class), row.getString("run_mode"));
	}

	/** Fits text from the AI service to its column. A null character cannot be stored. */
	private static String cut(String value, int length) {
		if (value == null) {
			return null;
		}
		String clean = value.replace("\0", "");
		return clean.length() <= length ? clean : clean.substring(0, length);
	}

	record NewRun(UUID id, UUID orgId, UUID projectId, UUID requestedBy, UUID taskId, UUID agentVersionId,
			int contractVersion, String previousTaskStatus, String provider, String model) {
	}

	record ActiveRun(UUID taskId, String previousTaskStatus, UUID requestedBy) {
	}

	record Target(UUID projectId, int contractVersion) {
	}

	record Spent(int tokens, BigDecimal costUsd) {
	}

	private record Totals(int input, int output) {
	}

	record SubmissionView(String outputKind, int contractVersion, JsonNode content, JsonNode criteriaReport,
			JsonNode checkResults) {
	}

	record RunView(UUID id, UUID taskId, UUID agentId, String agentName, int agentVersion, int contractVersion,
			String status, String errorCode, String reason, String provider, String model, int inputTokens,
			int outputTokens, BigDecimal costUsd, int stepsUsed, List<Step> steps, SubmissionView submission,
			OffsetDateTime createdAt, OffsetDateTime finishedAt, String mode) {
	}

}
