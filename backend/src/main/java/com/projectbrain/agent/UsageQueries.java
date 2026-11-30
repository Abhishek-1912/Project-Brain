package com.projectbrain.agent;

import java.math.BigDecimal;
import java.time.OffsetDateTime;
import java.util.ArrayList;
import java.util.Comparator;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.UUID;

import com.projectbrain.agent.api.ModelPricing;
import org.springframework.jdbc.core.simple.JdbcClient;
import org.springframework.stereotype.Component;

/**
 * Spend is every AI run plus every knowledge answer. Months are calendar months in UTC. Every method must run inside
 * an organization transaction.
 */
@Component
class UsageQueries {

	private static final String THIS_MONTH = "date_trunc('month', now(), 'UTC')";

	private static final int RECENT_RUNS = 50;

	private final JdbcClient jdbc;

	private final ModelPricing pricing;

	UsageQueries(JdbcClient jdbc, ModelPricing pricing) {
		this.jdbc = jdbc;
		this.pricing = pricing;
	}

	Spend month(UUID orgId) {
		Spend runs = jdbc.sql("""
				SELECT COALESCE(SUM(cost_usd), 0) AS cost, COALESCE(SUM(input_tokens + output_tokens), 0) AS tokens
				FROM brain.ai_runs
				WHERE organization_id = :orgId AND created_at >= %s
				""".formatted(THIS_MONTH))
			.param("orgId", orgId)
			.query((row, rowNumber) -> new Spend(row.getBigDecimal("cost"), row.getLong("tokens")))
			.single();
		// Knowledge answers store tokens only, so they are priced here, per model.
		return jdbc.sql("""
				SELECT provider, model, SUM(input_tokens) AS input_tokens, SUM(output_tokens) AS output_tokens
				FROM brain.knowledge_answers
				WHERE organization_id = :orgId AND created_at >= %s
				GROUP BY provider, model
				""".formatted(THIS_MONTH))
			.param("orgId", orgId)
			.query((row, rowNumber) -> priced(row.getString("provider"), row.getString("model"),
					row.getLong("input_tokens"), row.getLong("output_tokens")))
			.list()
			.stream()
			.reduce(runs, Spend::plus);
	}

	List<ProjectSpend> byProject(UUID orgId) {
		Map<UUID, ProjectSpend> projects = new LinkedHashMap<>();
		jdbc.sql("""
				SELECT p.id, p.name,
				       COALESCE(SUM(r.cost_usd) FILTER (WHERE r.created_at >= %1$s), 0) AS month_cost,
				       COALESCE(SUM(r.input_tokens + r.output_tokens) FILTER (WHERE r.created_at >= %1$s), 0) AS month_tokens,
				       SUM(r.cost_usd) AS total_cost, SUM(r.input_tokens + r.output_tokens) AS total_tokens
				FROM brain.ai_runs r
				JOIN brain.projects p ON p.organization_id = r.organization_id AND p.id = r.project_id
				WHERE r.organization_id = :orgId
				GROUP BY p.id, p.name
				""".formatted(THIS_MONTH))
			.param("orgId", orgId)
			.query((row, rowNumber) -> new ProjectSpend(row.getObject("id", UUID.class), row.getString("name"),
					row.getBigDecimal("month_cost"), row.getLong("month_tokens"), row.getBigDecimal("total_cost"),
					row.getLong("total_tokens")))
			.list()
			.forEach(spend -> projects.put(spend.projectId(), spend));
		jdbc.sql("""
				SELECT p.id, p.name, a.provider, a.model, a.created_at >= %s AS this_month,
				       SUM(a.input_tokens) AS input_tokens, SUM(a.output_tokens) AS output_tokens
				FROM brain.knowledge_answers a
				JOIN brain.projects p ON p.organization_id = a.organization_id AND p.id = a.project_id
				WHERE a.organization_id = :orgId
				GROUP BY p.id, p.name, a.provider, a.model, this_month
				""".formatted(THIS_MONTH))
			.param("orgId", orgId)
			.query((row, rowNumber) -> {
				Spend spend = priced(row.getString("provider"), row.getString("model"), row.getLong("input_tokens"),
						row.getLong("output_tokens"));
				Spend month = row.getBoolean("this_month") ? spend : Spend.NONE;
				return new ProjectSpend(row.getObject("id", UUID.class), row.getString("name"), month.costUsd(),
						month.tokens(), spend.costUsd(), spend.tokens());
			})
			.list()
			.forEach(spend -> projects.merge(spend.projectId(), spend, ProjectSpend::plus));
		List<ProjectSpend> sorted = new ArrayList<>(projects.values());
		sorted.sort(Comparator.comparing(ProjectSpend::monthCostUsd)
			.thenComparing(ProjectSpend::monthTokens)
			.reversed()
			.thenComparing(ProjectSpend::name));
		return sorted;
	}

	List<AgentSpend> byAgent(UUID orgId) {
		return jdbc.sql("""
				SELECT d.id, d.name,
				       COALESCE(SUM(r.cost_usd) FILTER (WHERE r.created_at >= %1$s), 0) AS month_cost,
				       COALESCE(SUM(r.input_tokens + r.output_tokens) FILTER (WHERE r.created_at >= %1$s), 0) AS month_tokens,
				       SUM(r.cost_usd) AS total_cost, SUM(r.input_tokens + r.output_tokens) AS total_tokens
				FROM brain.ai_runs r
				JOIN brain.agent_definition_versions v
				    ON v.organization_id = r.organization_id AND v.id = r.agent_version_id
				JOIN brain.agent_definitions d ON d.organization_id = v.organization_id AND d.id = v.agent_id
				WHERE r.organization_id = :orgId
				GROUP BY d.id, d.name
				ORDER BY month_cost DESC, month_tokens DESC, d.name
				""".formatted(THIS_MONTH))
			.param("orgId", orgId)
			.query((row, rowNumber) -> new AgentSpend(row.getObject("id", UUID.class), row.getString("name"),
					row.getBigDecimal("month_cost"), row.getLong("month_tokens"), row.getBigDecimal("total_cost"),
					row.getLong("total_tokens")))
			.list();
	}

	List<RecentRun> recentRuns(UUID orgId) {
		return jdbc.sql("""
				SELECT r.id, r.run_type, r.project_id, r.task_id, d.name AS agent_name, r.provider, r.model,
				       r.input_tokens, r.output_tokens, r.cost_usd, r.status, r.created_at, r.worker_seconds
				FROM brain.ai_runs r
				LEFT JOIN brain.agent_definition_versions v
				    ON v.organization_id = r.organization_id AND v.id = r.agent_version_id
				LEFT JOIN brain.agent_definitions d ON d.organization_id = v.organization_id AND d.id = v.agent_id
				WHERE r.organization_id = :orgId
				ORDER BY r.created_at DESC, r.id
				LIMIT %d
				""".formatted(RECENT_RUNS))
			.param("orgId", orgId)
			.query((row, rowNumber) -> new RecentRun(row.getObject("id", UUID.class), row.getString("run_type"),
					row.getObject("project_id", UUID.class), row.getObject("task_id", UUID.class),
					row.getString("agent_name"), row.getString("provider"), row.getString("model"),
					row.getInt("input_tokens"), row.getInt("output_tokens"), row.getBigDecimal("cost_usd"),
					row.getString("status"), row.getObject("created_at", OffsetDateTime.class),
					row.getInt("worker_seconds")))
			.list();
	}

	private Spend priced(String provider, String model, long inputTokens, long outputTokens) {
		return new Spend(pricing.cost(provider, model, inputTokens, outputTokens), inputTokens + outputTokens);
	}

	record Spend(BigDecimal costUsd, long tokens) {

		static final Spend NONE = new Spend(BigDecimal.ZERO, 0);

		Spend plus(Spend other) {
			return new Spend(costUsd.add(other.costUsd), tokens + other.tokens);
		}

	}

	record ProjectSpend(UUID projectId, String name, BigDecimal monthCostUsd, long monthTokens,
			BigDecimal totalCostUsd, long totalTokens) {

		ProjectSpend plus(ProjectSpend other) {
			return new ProjectSpend(projectId, name, monthCostUsd.add(other.monthCostUsd),
					monthTokens + other.monthTokens, totalCostUsd.add(other.totalCostUsd),
					totalTokens + other.totalTokens);
		}

	}

	record AgentSpend(UUID agentId, String name, BigDecimal monthCostUsd, long monthTokens, BigDecimal totalCostUsd,
			long totalTokens) {
	}

	record RecentRun(UUID runId, String runType, UUID projectId, UUID taskId, String agentName, String provider,
			String model, int inputTokens, int outputTokens, BigDecimal costUsd, String status,
			OffsetDateTime createdAt, int workerSeconds) {
	}

}
