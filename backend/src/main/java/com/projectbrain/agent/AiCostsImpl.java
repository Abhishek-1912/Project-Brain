package com.projectbrain.agent;

import java.math.BigDecimal;
import java.time.YearMonth;
import java.util.Comparator;
import java.util.List;
import java.util.Map;
import java.util.TreeMap;
import java.util.UUID;

import com.projectbrain.agent.api.AiCosts;
import com.projectbrain.agent.api.ModelPricing;
import org.springframework.jdbc.core.simple.JdbcClient;
import org.springframework.stereotype.Component;

@Component
class AiCostsImpl implements AiCosts {

	private final JdbcClient jdbc;

	private final ModelPricing pricing;

	AiCostsImpl(JdbcClient jdbc, ModelPricing pricing) {
		this.jdbc = jdbc;
		this.pricing = pricing;
	}

	@Override
	public List<AiCostRow> costByProjectAndMonth(UUID orgId) {
		Map<String, AiCostRow> buckets = new TreeMap<>();
		jdbc.sql("""
				SELECT project_id, to_char(created_at AT TIME ZONE 'Asia/Kolkata', 'YYYY-MM') AS month,
				       COALESCE(SUM(cost_usd), 0) AS cost
				FROM brain.ai_runs WHERE organization_id = :orgId GROUP BY project_id, month
				""")
			.param("orgId", orgId)
			.query((row, n) -> new AiCostRow(row.getObject("project_id", UUID.class), YearMonth.parse(row.getString("month")),
					row.getBigDecimal("cost")))
			.list()
			.forEach(r -> add(buckets, r));
		// Knowledge answers store tokens only, so they are priced here, per model, like the usage page.
		jdbc.sql("""
				SELECT project_id, to_char(created_at AT TIME ZONE 'Asia/Kolkata', 'YYYY-MM') AS month, provider, model,
				       SUM(input_tokens) AS input_tokens, SUM(output_tokens) AS output_tokens
				FROM brain.knowledge_answers WHERE organization_id = :orgId GROUP BY project_id, month, provider, model
				""")
			.param("orgId", orgId)
			.query((row, n) -> new AiCostRow(row.getObject("project_id", UUID.class), YearMonth.parse(row.getString("month")),
					pricing.cost(row.getString("provider"), row.getString("model"), row.getLong("input_tokens"),
							row.getLong("output_tokens"))))
			.list()
			.forEach(r -> add(buckets, r));
		return buckets.values()
			.stream()
			.sorted(Comparator.comparing(AiCostRow::projectId).thenComparing(AiCostRow::month))
			.toList();
	}

	private static void add(Map<String, AiCostRow> buckets, AiCostRow row) {
		String key = row.projectId() + "|" + row.month();
		buckets.merge(key, row, (a, b) -> new AiCostRow(a.projectId(), a.month(), a.costUsd().add(b.costUsd())));
	}

}
