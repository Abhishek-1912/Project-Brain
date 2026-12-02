package com.projectbrain;

import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.jsonPath;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.status;

import java.util.UUID;

import com.projectbrain.support.CommercialApiTestBase;
import org.junit.jupiter.api.Test;
import org.springframework.test.web.servlet.ResultActions;
import tools.jackson.databind.JsonNode;

class ProjectsReportApiTest extends CommercialApiTestBase {

	private JsonNode row(Org o, UUID project, boolean activeOnly) throws Exception {
		JsonNode rows = body(get(o.owner(), o.path("/reports/projects?activeOnly=" + activeOnly))).get("rows");
		for (JsonNode r : rows) {
			if (r.get("projectId").asString().equals(project.toString())) {
				return r;
			}
		}
		return null;
	}

	private int position(Org o, UUID project) throws Exception {
		JsonNode rows = body(get(o.owner(), o.path("/reports/projects"))).get("rows");
		for (int i = 0; i < rows.size(); i++) {
			if (rows.get(i).get("projectId").asString().equals(project.toString())) {
				return i;
			}
		}
		return -1;
	}

	@Test
	void aProjectWithOnlyACostEntryIsListedWithANegativeMarginAndNoPercent() throws Exception {
		Org o = org();
		seedBillingSettings(o, null, null);
		UUID project = linkedProject(o, "Acme");
		addCost(o, project, "DEVELOPER", "300", "2026-12-01");
		JsonNode r = row(o, project, true);
		org.assertj.core.api.Assertions.assertThat(r).isNotNull();
		org.assertj.core.api.Assertions.assertThat(r.get("revenueInvoiced").asString()).isEqualTo("0.00");
		org.assertj.core.api.Assertions.assertThat(r.get("actualCost").asString()).isEqualTo("300.00");
		org.assertj.core.api.Assertions.assertThat(r.get("marginInvoiced").asString()).isEqualTo("-300.00");
		org.assertj.core.api.Assertions.assertThat(r.get("marginInvoicedPercent").isNull()).isTrue();
		org.assertj.core.api.Assertions.assertThat(r.get("marginUnavailable").isNull()).isTrue();
		org.assertj.core.api.Assertions.assertThat(r.get("clientName").asString()).isEqualTo("Acme");
	}

	@Test
	void projectsAreRankedByMarginAndUnavailableOnesSitAtTheBottom() throws Exception {
		Org o = org();
		seedBillingSettings(o, null, null);
		UUID low = linkedProject(o, "Low");
		UUID good = linkedProject(o, "Good");
		UUID usd = linkedProject(o, "Usd");
		UUID mixed = linkedProject(o, "Mixed");
		sentInvoiceFor(o, low, "INR", "1000");
		addCost(o, low, "DEVELOPER", "900", "2026-12-01");
		sentInvoiceFor(o, good, "INR", "1000");
		addCost(o, good, "DEVELOPER", "200", "2026-12-01");
		sentInvoiceFor(o, usd, "USD", "1000");
		addCost(o, usd, "OTHER", "50", "2026-12-01");
		sentInvoiceFor(o, mixed, "INR", "1000");
		sentInvoiceFor(o, mixed, "USD", "1000");
		org.assertj.core.api.Assertions.assertThat(position(o, good)).isLessThan(position(o, low));
		org.assertj.core.api.Assertions.assertThat(position(o, low)).isLessThan(position(o, usd));
		org.assertj.core.api.Assertions.assertThat(position(o, low)).isLessThan(position(o, mixed));
		JsonNode usdRow = row(o, usd, true);
		org.assertj.core.api.Assertions.assertThat(usdRow.get("marginUnavailable").asString()).isEqualTo("NOT_INR");
		org.assertj.core.api.Assertions.assertThat(usdRow.get("marginInvoiced").isNull()).isTrue();
		org.assertj.core.api.Assertions.assertThat(usdRow.get("actualCost").asString()).isEqualTo("50.00");
		JsonNode mixedRow = row(o, mixed, true);
		org.assertj.core.api.Assertions.assertThat(mixedRow.get("marginUnavailable").asString()).isEqualTo("MIXED_CURRENCY");
		org.assertj.core.api.Assertions.assertThat(mixedRow.get("revenueInvoiced").isNull()).isTrue();
		org.assertj.core.api.Assertions.assertThat(mixedRow.get("revenueReceived").isNull()).isTrue();
		org.assertj.core.api.Assertions.assertThat(row(o, good, true).get("marginInvoiced").asString()).isEqualTo("800.00");
	}

	@Test
	void archivedProjectsAppearOnlyUnderAll() throws Exception {
		Org o = org();
		seedBillingSettings(o, null, null);
		UUID project = linkedProject(o, "Old");
		execute("UPDATE brain.projects SET status = 'ARCHIVED' WHERE id = ?", project);
		addCost(o, project, "OTHER", "10", "2026-12-01");
		org.assertj.core.api.Assertions.assertThat(row(o, project, true)).isNull();
		org.assertj.core.api.Assertions.assertThat(row(o, project, false)).isNotNull();
	}

	@Test
	void withoutARateAiCostHidesTheMarginUntilTheRateIsSet() throws Exception {
		Org o = org();
		seedBillingSettings(o, null, null);
		UUID project = linkedProject(o, "Acme");
		sentInvoiceFor(o, project, "INR", "1000");
		seedAiRun(o, project, "2.000000", "2026-12-01T10:00:00Z");
		JsonNode before = row(o, project, true);
		org.assertj.core.api.Assertions.assertThat(before.get("marginUnavailable").asString()).isEqualTo("NO_RATE");
		org.assertj.core.api.Assertions.assertThat(before.get("marginInvoiced").isNull()).isTrue();
		org.assertj.core.api.Assertions.assertThat(before.get("revenueInvoiced").asString()).isEqualTo("1000.00");
		setRate(o, "83.5");
		JsonNode after = row(o, project, true);
		org.assertj.core.api.Assertions.assertThat(after.get("marginUnavailable").isNull()).isTrue();
		org.assertj.core.api.Assertions.assertThat(after.get("actualCost").asString()).isEqualTo("167.00");
		org.assertj.core.api.Assertions.assertThat(after.get("marginInvoiced").asString()).isEqualTo("833.00");
	}

	@Test
	void aCancelledInvoiceLeavesTheRevenue() throws Exception {
		Org o = org();
		seedBillingSettings(o, null, null);
		UUID project = linkedProject(o, "Acme");
		addCost(o, project, "OTHER", "10", "2026-12-01");
		String invoice = sentInvoiceFor(o, project, "INR", "1000");
		org.assertj.core.api.Assertions.assertThat(row(o, project, true).get("revenueInvoiced").asString()).isEqualTo("1000.00");
		post(o.owner(), o.path("/invoices/" + invoice + "/cancel"), java.util.Map.of("reason", "Duplicate"))
			.andExpect(status().isOk());
		org.assertj.core.api.Assertions.assertThat(row(o, project, true).get("revenueInvoiced").asString()).isEqualTo("0.00");
	}

	@Test
	void onlyOwnerAndAdminSeeTheReportAndOtherOrganizationsAreInvisible() throws Exception {
		Org o = org();
		Org other = org();
		seedBillingSettings(o, null, null);
		UUID project = linkedProject(o, "Acme");
		addCost(o, project, "OTHER", "10", "2026-12-01");
		UUID portal = seedPortalUser(o, seedClient(o, "Portal Co"), "Asha");
		for (UUID user : new UUID[] { o.member(), o.viewer(), portal, o.outsider() }) {
			get(user, o.path("/reports/projects")).andExpect(status().is4xxClientError());
		}
		get(o.admin(), o.path("/reports/projects")).andExpect(status().isOk());
		ResultActions theirs = get(other.owner(), other.path("/reports/projects"));
		theirs.andExpect(status().isOk()).andExpect(jsonPath("$.rows.length()").value(0));
	}

}
