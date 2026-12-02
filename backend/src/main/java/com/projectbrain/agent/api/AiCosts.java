package com.projectbrain.agent.api;

import java.math.BigDecimal;
import java.time.YearMonth;
import java.util.List;
import java.util.UUID;

/** AI cost per project and calendar month, for project profitability. Must run inside an organization transaction. */
public interface AiCosts {

	/**
	 * US dollars per project and month (calendar months in Asia/Kolkata): the stored cost of AI and agent runs plus
	 * knowledge answers priced with the model list, as the usage page does. A fixed number of queries.
	 */
	List<AiCostRow> costByProjectAndMonth(UUID orgId);

	record AiCostRow(UUID projectId, YearMonth month, BigDecimal costUsd) {
	}

}
