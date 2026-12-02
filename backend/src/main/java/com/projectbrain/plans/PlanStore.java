package com.projectbrain.plans;

import java.math.BigDecimal;
import java.util.Optional;

import org.springframework.jdbc.core.simple.JdbcClient;
import org.springframework.stereotype.Component;

/** The plans table. Plans are data; the app only reads them here. */
@Component
class PlanStore {

	private final JdbcClient jdbc;

	PlanStore(JdbcClient jdbc) {
		this.jdbc = jdbc;
	}

	Optional<Plan> find(String key) {
		return jdbc.sql("""
				SELECT key, name, members, projects, ai_monthly_usd, ai_monthly_tokens, agent_runs_per_month, storage_mb,
				    integrations, concurrent_coding_runs
				FROM brain.plans WHERE key = :key
				""")
			.param("key", key)
			.query((row, n) -> new Plan(row.getString("key"), row.getString("name"), (Integer) row.getObject("members"),
					(Integer) row.getObject("projects"), row.getBigDecimal("ai_monthly_usd"),
					(Long) row.getObject("ai_monthly_tokens"), (Integer) row.getObject("agent_runs_per_month"),
					(Integer) row.getObject("storage_mb"), (Integer) row.getObject("integrations"),
					(Integer) row.getObject("concurrent_coding_runs")))
			.optional();
	}

	/** Every limit is null when unlimited. */
	record Plan(String key, String name, Integer members, Integer projects, BigDecimal aiMonthlyUsd,
			Long aiMonthlyTokens, Integer agentRunsPerMonth, Integer storageMb, Integer integrations,
			Integer concurrentCodingRuns) {
	}

}
