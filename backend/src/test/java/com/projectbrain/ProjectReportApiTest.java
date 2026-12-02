package com.projectbrain;

import static org.assertj.core.api.Assertions.assertThat;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.jsonPath;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.status;

import java.util.Map;
import java.util.UUID;

import com.projectbrain.support.CommercialApiTestBase;
import org.junit.jupiter.api.Test;
import tools.jackson.databind.JsonNode;

class ProjectReportApiTest extends CommercialApiTestBase {

	private JsonNode line(JsonNode report, String kind) {
		for (JsonNode l : report.get("costs")) {
			if (l.get("kind").asString().equals(kind)) {
				return l;
			}
		}
		throw new AssertionError("no line " + kind);
	}

	@Test
	void estimatesAreComparedWithActualPerKind() throws Exception {
		Org o = org();
		seedBillingSettings(o, null, null);
		UUID project = linkedProject(o, "Acme");
		put(o.admin(), o.path("/projects/" + project + "/estimates"),
				Map.of("developer", "100", "infrastructure", "1000", "version", 0)).andExpect(status().isOk());
		addCost(o, project, "DEVELOPER", "150", "2026-12-01");
		addCost(o, project, "INFRASTRUCTURE", "500", "2026-12-01");
		addCost(o, project, "OTHER", "33", "2026-12-01");
		sentInvoiceFor(o, project, "INR", "2000");
		JsonNode r = body(get(o.admin(), o.path("/reports/projects/" + project)).andExpect(status().isOk()));
		JsonNode dev = line(r, "DEVELOPER");
		assertThat(dev.get("estimated").asString()).isEqualTo("100.00");
		assertThat(dev.get("actual").asString()).isEqualTo("150.00");
		assertThat(dev.get("difference").asString()).isEqualTo("50.00");
		assertThat(dev.get("overEstimate").asBoolean()).isTrue();
		JsonNode infra = line(r, "INFRASTRUCTURE");
		assertThat(infra.get("difference").asString()).isEqualTo("-500.00");
		assertThat(infra.get("overEstimate").asBoolean()).isFalse();
		assertThat(line(r, "OTHER").get("estimated").isNull()).isTrue();
		assertThat(line(r, "AI").get("actual").asString()).isEqualTo("0.00");
		assertThat(r.get("actualCostTotal").asString()).isEqualTo("683.00");
		assertThat(r.get("marginInvoiced").asString()).isEqualTo("1317.00");
		assertThat(r.get("revenue").get("invoiced").asString()).isEqualTo("2000.00");
	}

	@Test
	void theAiLineShowsDollarsWithoutARateAndRupeesWithOne() throws Exception {
		Org o = org();
		seedBillingSettings(o, null, null);
		UUID project = linkedProject(o, "Acme");
		put(o.owner(), o.path("/projects/" + project + "/estimates"), Map.of("ai", "100", "version", 0));
		seedAiRun(o, project, "2.000000", "2026-12-01T10:00:00Z");
		JsonNode before = body(get(o.owner(), o.path("/reports/projects/" + project)));
		assertThat(before.get("aiCostUsd").asString()).isEqualTo("2.000000");
		assertThat(line(before, "AI").get("actual").isNull()).isTrue();
		assertThat(line(before, "AI").get("overEstimate").asBoolean()).isFalse();
		assertThat(before.get("marginUnavailable").asString()).isEqualTo("NO_RATE");
		setRate(o, "83.5");
		JsonNode after = body(get(o.owner(), o.path("/reports/projects/" + project)));
		assertThat(after.get("rate").asString()).isEqualTo("83.5000");
		assertThat(line(after, "AI").get("actual").asString()).isEqualTo("167.00");
		assertThat(line(after, "AI").get("overEstimate").asBoolean()).isTrue();
	}

	@Test
	void aProjectOfAnotherOrganizationIsNotFoundAndOthersAreRefused() throws Exception {
		Org o = org();
		Org other = org();
		UUID foreign = seedProject(other.id(), other.owner(), "ACTIVE");
		UUID mine = seedProject(o.id(), o.owner(), "ACTIVE");
		get(o.owner(), o.path("/reports/projects/" + foreign)).andExpect(status().isNotFound());
		get(o.member(), o.path("/reports/projects/" + mine)).andExpect(status().isForbidden());
		get(o.admin(), o.path("/reports/projects/" + mine)).andExpect(status().isOk())
			.andExpect(jsonPath("$.actualCostTotal").value("0.00"));
	}

	@Test
	void aProjectInTwoCurrenciesShowsNoRevenueFiguresAndNoMargin() throws Exception {
		Org o = org();
		seedBillingSettings(o, null, null);
		UUID project = linkedProject(o, "Acme");
		sentInvoiceFor(o, project, "INR", "1000");
		sentInvoiceFor(o, project, "USD", "500");
		addCost(o, project, "OTHER", "40", "2026-12-01");
		JsonNode r = body(get(o.owner(), o.path("/reports/projects/" + project)).andExpect(status().isOk()));
		assertThat(r.get("marginUnavailable").asString()).isEqualTo("MIXED_CURRENCY");
		assertThat(r.get("marginInvoiced").isNull()).isTrue();
		assertThat(r.get("revenue").get("invoiced").isNull()).isTrue();
		assertThat(r.get("revenue").get("received").isNull()).isTrue();
		assertThat(r.get("revenue").get("receivedExTax").isNull()).isTrue();
		assertThat(r.get("actualCostTotal").asString()).isEqualTo("40.00");
	}

}
