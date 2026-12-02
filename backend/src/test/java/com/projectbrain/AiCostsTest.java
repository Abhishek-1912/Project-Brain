package com.projectbrain;

import static org.assertj.core.api.Assertions.assertThat;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.status;

import java.math.BigDecimal;
import java.time.YearMonth;
import java.util.List;
import java.util.UUID;

import com.projectbrain.agent.api.AiCosts;
import com.projectbrain.agent.api.AiCosts.AiCostRow;
import com.projectbrain.organization.api.OrgTx;
import com.projectbrain.support.CommercialApiTestBase;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import tools.jackson.databind.JsonNode;

class AiCostsTest extends CommercialApiTestBase {

	@Autowired
	private AiCosts aiCosts;

	@Autowired
	private OrgTx orgTx;

	private List<AiCostRow> rows(Org o) {
		return orgTx.withOrgContext(o.owner(), o.id(), () -> aiCosts.costByProjectAndMonth(o.id()));
	}

	@Test
	void monthsAreCalendarMonthsInIndiaTime() throws Exception {
		Org o = org();
		UUID project = seedProject(o.id(), o.owner(), "ACTIVE");
		seedAiRun(o, project, "2.500000", "2026-12-31T20:00:00Z");
		seedAiRun(o, project, "1.000000", "2026-12-31T10:00:00Z");
		List<AiCostRow> rows = rows(o);
		assertThat(rows).hasSize(2);
		assertThat(rows).filteredOn(r -> r.month().equals(YearMonth.of(2027, 1))).singleElement()
			.satisfies(r -> assertThat(r.costUsd()).isEqualByComparingTo("2.500000"));
		assertThat(rows).filteredOn(r -> r.month().equals(YearMonth.of(2026, 12))).singleElement()
			.satisfies(r -> assertThat(r.costUsd()).isEqualByComparingTo("1.000000"));
	}

	@Test
	void aKnowledgeAnswerIsPricedWithTheModelList() throws Exception {
		Org o = org();
		UUID project = seedProject(o.id(), o.owner(), "ACTIVE");
		seedKnowledgeAnswer(o, project, "gemini", "gemini-3.8-flash", 1_000_000, 0, "2026-12-10T10:00:00Z");
		seedKnowledgeAnswer(o, project, "groq", "openai/gpt-oss-120b", 5_000_000, 5_000_000, "2026-12-10T10:00:00Z");
		List<AiCostRow> rows = rows(o);
		assertThat(rows).hasSize(1);
		assertThat(rows.get(0).month()).isEqualTo(YearMonth.of(2026, 12));
		assertThat(rows.get(0).costUsd()).isEqualByComparingTo("1.500000");
	}

	@Test
	void theAllTimeTotalPerProjectAgreesWithTheUsagePage() throws Exception {
		Org o = org();
		UUID project = seedProject(o.id(), o.owner(), "ACTIVE");
		seedAiRun(o, project, "2.500000", "2026-11-20T10:00:00Z");
		seedAiRun(o, project, "0.250000", "2026-12-03T10:00:00Z");
		seedKnowledgeAnswer(o, project, "gemini", "gemini-3.8-flash", 2_000_000, 0, "2026-12-10T10:00:00Z");
		BigDecimal mine = rows(o).stream().map(AiCostRow::costUsd).reduce(BigDecimal.ZERO, BigDecimal::add);
		JsonNode usage = body(get(o.owner(), o.path("/usage")).andExpect(status().isOk()));
		BigDecimal onUsagePage = null;
		for (JsonNode row : usage.get("byProject")) {
			if (row.get("projectId").asString().equals(project.toString())) {
				onUsagePage = new BigDecimal(row.get("totalCostUsd").asString());
			}
		}
		assertThat(onUsagePage).isNotNull();
		assertThat(mine).isEqualByComparingTo(onUsagePage);
		assertThat(mine).isEqualByComparingTo("5.750000");
	}

}
