package com.projectbrain;

import static org.assertj.core.api.Assertions.assertThat;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.status;

import java.math.BigDecimal;
import java.time.YearMonth;
import java.util.HashMap;
import java.util.List;
import java.util.Map;
import java.util.UUID;

import com.projectbrain.billing.api.BillingReports;
import com.projectbrain.billing.api.BillingReports.MonthlyReceivedRow;
import com.projectbrain.billing.api.BillingReports.MonthlyRevenueRow;
import com.projectbrain.billing.api.BillingReports.ProjectRevenueRow;
import com.projectbrain.organization.api.OrgTx;
import com.projectbrain.support.CommercialApiTestBase;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;

class BillingReportsTest extends CommercialApiTestBase {

	@Autowired
	private BillingReports reports;

	@Autowired
	private OrgTx orgTx;

	private record Setup(Org o, UUID project) {
	}

	private Setup setup() throws Exception {
		Org o = org();
		UUID client = seedClient(o, "Acme");
		UUID project = seedProject(o.id(), o.owner(), "ACTIVE");
		linkProject(o, client, project);
		seedBillingSettings(o, "GST", "18.00");
		return new Setup(o, project);
	}

	private String sentInvoice(Setup s, String currency) throws Exception {
		Map<String, Object> body = new HashMap<>();
		body.put("projectId", s.project());
		body.put("currency", currency);
		body.put("lines", List.of(line("Work", "1", "1000")));
		String id = idOf(post(s.o().owner(), s.o().path("/invoices"), body).andExpect(status().isCreated()));
		post(s.o().owner(), s.o().path("/invoices/" + id + "/send"), Map.of()).andExpect(status().isOk());
		return id;
	}

	private void pay(Setup s, String invoice, String amount, String receivedOn) throws Exception {
		post(s.o().owner(), s.o().path("/invoices/" + invoice + "/payments"),
				Map.of("amount", amount, "method", "UPI", "receivedOn", receivedOn)).andExpect(status().isOk());
	}

	private <T> T inOrg(Setup s, java.util.function.Supplier<T> work) {
		return orgTx.withOrgContext(s.o().owner(), s.o().id(), work);
	}

	@Test
	void revenueByProjectSplitsOutTaxAndIgnoresDraftsAndCancelledInvoices() throws Exception {
		Setup s = setup();
		String sent = sentInvoice(s, "INR");
		pay(s, sent, "590.00", "2026-12-05");
		Map<String, Object> draft = new HashMap<>();
		draft.put("projectId", s.project());
		draft.put("currency", "INR");
		draft.put("lines", List.of(line("Draft", "1", "5000")));
		post(s.o().owner(), s.o().path("/invoices"), draft).andExpect(status().isCreated());
		String cancelled = sentInvoice(s, "INR");
		post(s.o().owner(), s.o().path("/invoices/" + cancelled + "/cancel"), Map.of("reason", "Duplicate"));

		List<ProjectRevenueRow> rows = inOrg(s, () -> reports.revenueByProject(s.o().id()));
		assertThat(rows).hasSize(1);
		ProjectRevenueRow row = rows.get(0);
		assertThat(row.projectId()).isEqualTo(s.project());
		assertThat(row.currency()).isEqualTo("INR");
		assertThat(row.invoicedSubtotal()).isEqualByComparingTo("1000.00");
		assertThat(row.invoicedTotal()).isEqualByComparingTo("1180.00");
		assertThat(row.received()).isEqualByComparingTo("590.00");
		assertThat(row.receivedExTax()).isEqualByComparingTo("500.00");
		assertThat(row.mixedCurrencies()).isFalse();
	}

	@Test
	void twoCurrenciesSetTheMixedFlag() throws Exception {
		Setup s = setup();
		sentInvoice(s, "INR");
		sentInvoice(s, "USD");
		List<ProjectRevenueRow> rows = inOrg(s, () -> reports.revenueByProject(s.o().id()));
		assertThat(rows).hasSize(1);
		assertThat(rows.get(0).mixedCurrencies()).isTrue();
	}

	@Test
	void invoicedByMonthUsesTheIssueDate() throws Exception {
		Setup s = setup();
		String december = sentInvoice(s, "INR");
		String november = sentInvoice(s, "INR");
		execute("UPDATE brain.invoices SET issue_date = DATE '2026-12-01' WHERE id = ?::uuid", december);
		execute("UPDATE brain.invoices SET issue_date = DATE '2026-11-30' WHERE id = ?::uuid", november);
		List<MonthlyRevenueRow> rows = inOrg(s,
				() -> reports.invoicedByMonth(s.o().id(), YearMonth.of(2026, 1), YearMonth.of(2026, 12)));
		assertThat(rows).extracting(MonthlyRevenueRow::month)
			.containsExactlyInAnyOrder(YearMonth.of(2026, 12), YearMonth.of(2026, 11));
		assertThat(rows).allSatisfy(r -> {
			assertThat(r.currency()).isEqualTo("INR");
			assertThat(r.invoicedSubtotal()).isEqualByComparingTo(new BigDecimal("1000.00"));
			assertThat(r.invoiceCount()).isEqualTo(1);
		});
	}

	@Test
	void receivedByMonthIgnoresVoidedPayments() throws Exception {
		Setup s = setup();
		String invoice = sentInvoice(s, "INR");
		pay(s, invoice, "100.00", "2026-12-05");
		pay(s, invoice, "50.00", "2026-11-30");
		String voided = body(get(s.o().owner(), s.o().path("/invoices/" + invoice))).get("payments").get(1).get("id").asString();
		post(s.o().owner(), s.o().path("/payments/" + voided + "/void"), Map.of("reason", "Typo")).andExpect(status().isOk());
		List<MonthlyReceivedRow> rows = inOrg(s,
				() -> reports.receivedByMonth(s.o().id(), YearMonth.of(2026, 1), YearMonth.of(2026, 12)));
		assertThat(rows).hasSize(1);
		assertThat(rows.get(0).month()).isEqualTo(YearMonth.of(2026, 12));
		assertThat(rows.get(0).received()).isEqualByComparingTo("100.00");
	}

	@Test
	void everyReadWorksForAnOrganizationWithNoInvoices() throws Exception {
		Setup s = setup();
		assertThat(inOrg(s, () -> reports.revenueByProject(s.o().id()))).isEmpty();
		assertThat(inOrg(s, () -> reports.invoicedByMonth(s.o().id(), YearMonth.of(2026, 1), YearMonth.of(2026, 12)))).isEmpty();
		assertThat(inOrg(s, () -> reports.receivedByMonth(s.o().id(), YearMonth.of(2026, 1), YearMonth.of(2026, 12)))).isEmpty();
	}

}
