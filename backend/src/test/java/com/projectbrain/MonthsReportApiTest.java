package com.projectbrain;

import static org.assertj.core.api.Assertions.assertThat;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.status;

import java.math.BigDecimal;
import java.time.YearMonth;
import java.time.ZoneId;
import java.util.Map;
import java.util.UUID;

import com.projectbrain.support.CommercialApiTestBase;
import org.junit.jupiter.api.Test;
import tools.jackson.databind.JsonNode;

class MonthsReportApiTest extends CommercialApiTestBase {

	private static final YearMonth NOW = YearMonth.now(ZoneId.of("Asia/Kolkata"));

	private JsonNode months(Org o) throws Exception {
		return body(get(o.owner(), o.path("/reports/months")).andExpect(status().isOk()));
	}

	private JsonNode month(Org o, YearMonth m) throws Exception {
		for (JsonNode row : months(o)) {
			if (row.get("month").asString().equals(m.toString())) {
				return row;
			}
		}
		throw new AssertionError("no month " + m);
	}

	@Test
	void twelveMonthsNewestFirst() throws Exception {
		Org o = org();
		JsonNode rows = months(o);
		assertThat(rows.size()).isEqualTo(12);
		assertThat(rows.get(0).get("month").asString()).isEqualTo(NOW.toString());
		assertThat(rows.get(11).get("month").asString()).isEqualTo(NOW.minusMonths(11).toString());
		assertThat(rows.get(0).get("revenueInvoiced").asString()).isEqualTo("0.00");
	}

	@Test
	void entriesOnEitherSideOfAMonthEdgeLandInDifferentMonths() throws Exception {
		Org o = org();
		seedBillingSettings(o, null, null);
		UUID project = linkedProject(o, "Acme");
		YearMonth previous = NOW.minusMonths(1);
		addCost(o, project, "OTHER", "100", previous.atEndOfMonth().toString());
		addCost(o, project, "OTHER", "30", NOW.atDay(1).toString());
		assertThat(month(o, previous).get("actualCost").asString()).isEqualTo("100.00");
		assertThat(month(o, NOW).get("actualCost").asString()).isEqualTo("30.00");
	}

	@Test
	void anAiRunLateOnTheLastUtcDayBelongsToTheNextMonthInIndia() throws Exception {
		Org o = org();
		UUID project = seedProject(o.id(), o.owner(), "ACTIVE");
		setRate(o, "80");
		seedAiRun(o, project, "1.000000", NOW.minusMonths(1).atEndOfMonth() + "T20:00:00Z");
		assertThat(month(o, NOW).get("actualCost").asString()).isEqualTo("80.00");
		assertThat(month(o, NOW.minusMonths(1)).get("actualCost").asString()).isEqualTo("0.00");
	}

	@Test
	void anInvoiceInAnotherCurrencyIsLeftOutAndCounted() throws Exception {
		Org o = org();
		seedBillingSettings(o, null, null);
		UUID project = linkedProject(o, "Acme");
		sentInvoiceFor(o, project, "USD", "1000");
		sentInvoiceFor(o, project, "INR", "500");
		JsonNode current = month(o, NOW);
		assertThat(current.get("revenueInvoiced").asString()).isEqualTo("500.00");
		assertThat(current.get("otherCurrencyInvoices").asInt()).isEqualTo(1);
		// The costs of the project billed in dollars are still counted, so a result would be wrong: none is shown.
		assertThat(current.get("result").isNull()).isTrue();
		assertThat(current.get("resultUnavailable").asString()).isEqualTo("OTHER_CURRENCY");
	}

	@Test
	void aMonthWithAiCostAndNoRateHasNoResult() throws Exception {
		Org o = org();
		seedBillingSettings(o, null, null);
		UUID project = linkedProject(o, "Acme");
		sentInvoiceFor(o, project, "INR", "1000");
		seedAiRun(o, project, "1.000000", NOW.atDay(2) + "T10:00:00Z");
		JsonNode current = month(o, NOW);
		assertThat(current.get("result").isNull()).isTrue();
		assertThat(current.get("resultUnavailable").asString()).isEqualTo("NO_RATE");
		assertThat(current.get("revenueInvoiced").asString()).isEqualTo("1000.00");
		JsonNode empty = month(o, NOW.minusMonths(3));
		assertThat(empty.get("result").asString()).isEqualTo("0.00");
	}

	@Test
	void aCancelledInvoiceLeavesItsMonth() throws Exception {
		Org o = org();
		seedBillingSettings(o, null, null);
		UUID project = linkedProject(o, "Acme");
		String invoice = sentInvoiceFor(o, project, "INR", "1000");
		assertThat(month(o, NOW).get("revenueInvoiced").asString()).isEqualTo("1000.00");
		post(o.owner(), o.path("/invoices/" + invoice + "/cancel"), Map.of("reason", "Duplicate")).andExpect(status().isOk());
		assertThat(month(o, NOW).get("revenueInvoiced").asString()).isEqualTo("0.00");
	}

	@Test
	void theProjectsTabAndTheMonthsTabAgreeOnAiCostToThePaisa() throws Exception {
		Org o = org();
		UUID project = seedProject(o.id(), o.owner(), "ACTIVE");
		setRate(o, "83.3333");
		seedAiRun(o, project, "1.234567", NOW.atDay(2) + "T10:00:00Z");
		seedAiRun(o, project, "0.765433", NOW.atDay(3) + "T10:00:00Z");
		seedAiRun(o, project, "0.333333", NOW.minusMonths(1).atDay(5) + "T10:00:00Z");
		BigDecimal monthsTotal = BigDecimal.ZERO;
		for (JsonNode row : months(o)) {
			monthsTotal = monthsTotal.add(new BigDecimal(row.get("actualCost").asString()));
		}
		JsonNode rows = body(get(o.owner(), o.path("/reports/projects"))).get("rows");
		BigDecimal projectTotal = null;
		for (JsonNode r : rows) {
			if (r.get("projectId").asString().equals(project.toString())) {
				projectTotal = new BigDecimal(r.get("actualCost").asString());
			}
		}
		assertThat(projectTotal).isNotNull();
		assertThat(monthsTotal).isEqualByComparingTo(projectTotal);
	}

}
