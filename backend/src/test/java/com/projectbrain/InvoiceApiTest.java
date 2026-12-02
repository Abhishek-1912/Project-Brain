package com.projectbrain;

import static org.assertj.core.api.Assertions.assertThat;
import static org.hamcrest.Matchers.matchesPattern;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.jsonPath;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.status;

import java.math.BigDecimal;
import java.util.HashMap;
import java.util.List;
import java.util.Map;
import java.util.UUID;
import java.util.concurrent.Callable;
import java.util.concurrent.ExecutorService;
import java.util.concurrent.Executors;

import com.projectbrain.billing.api.BillingTotals;
import com.projectbrain.organization.api.OrgTx;
import com.projectbrain.support.CommercialApiTestBase;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;

class InvoiceApiTest extends CommercialApiTestBase {

	@Autowired
	private BillingTotals totals;

	@Autowired
	private OrgTx orgTx;

	@Test
	void aManualDraftHasItsTotalsAndADefaultDueDate() throws Exception {
		Org o = org();
		UUID client = seedClient(o, "Acme");
		UUID project = seedProject(o.id(), o.owner(), "ACTIVE");
		linkProject(o, client, project);
		seedBillingSettings(o, "GST", "18.00");
		post(o.admin(), o.path("/invoices"), invoice(project)).andExpect(status().isCreated())
			.andExpect(jsonPath("$.status").value("DRAFT"))
			.andExpect(jsonPath("$.clientId").value(client.toString()))
			.andExpect(jsonPath("$.total").value("1180.00"))
			.andExpect(jsonPath("$.amountDue").value("1180.00"))
			.andExpect(jsonPath("$.dueDate").exists());
		post(o.member(), o.path("/invoices"), invoice(project)).andExpect(status().isForbidden());
		UUID unlinked = seedProject(o.id(), o.owner(), "ACTIVE");
		post(o.admin(), o.path("/invoices"), invoice(unlinked)).andExpect(status().isConflict())
			.andExpect(jsonPath("$.detail").value("Link this project to a client first."));
	}

	@Test
	void aMilestoneGetsOneLiveInvoiceOnlyOnAnAcceptedContract() throws Exception {
		Org o = org();
		UUID client = seedClient(o, "Acme");
		UUID[] sent = seedAcceptedContract(o, client, "SENT");
		post(o.owner(), o.path("/contracts/" + sent[1] + "/milestones/" + sent[2] + "/invoice"), Map.of())
			.andExpect(status().isConflict())
			.andExpect(jsonPath("$.detail").value("The client has not accepted this contract yet."));
		UUID[] accepted = seedAcceptedContract(o, client, "ACCEPTED");
		String first = idOf(post(o.owner(), o.path("/contracts/" + accepted[1] + "/milestones/" + accepted[2] + "/invoice"),
				Map.of())
			.andExpect(status().isCreated())
			.andExpect(jsonPath("$.lines[0].description").value("Design"))
			.andExpect(jsonPath("$.subtotal").value("50000.00"))
			.andExpect(jsonPath("$.milestoneId").value(accepted[2].toString())));
		post(o.owner(), o.path("/contracts/" + accepted[1] + "/milestones/" + accepted[2] + "/invoice"), Map.of())
			.andExpect(status().isConflict())
			.andExpect(jsonPath("$.detail").value("This milestone already has an invoice."));
		post(o.owner(), o.path("/invoices/" + first + "/send"), Map.of()).andExpect(status().isOk());
		post(o.admin(), o.path("/invoices/" + first + "/cancel"), Map.of("reason", "Wrong")).andExpect(status().isForbidden());
		post(o.owner(), o.path("/invoices/" + first + "/cancel"), Map.of("reason", " ")).andExpect(status().isUnprocessableContent())
			.andExpect(jsonPath("$.detail").value("Give a reason."));
		post(o.owner(), o.path("/invoices/" + first + "/cancel"), Map.of("reason", "Wrong amount")).andExpect(status().isOk())
			.andExpect(jsonPath("$.status").value("CANCELLED"));
		post(o.owner(), o.path("/contracts/" + accepted[1] + "/milestones/" + accepted[2] + "/invoice"), Map.of())
			.andExpect(status().isCreated());
		assertThat(audits(o, "INVOICE_CANCELLED")).isEqualTo(1);
		assertThat(auditsMentioning(o, "Wrong amount")).isZero();
	}

	@Test
	void sendingNumbersAndFreezesTheInvoice() throws Exception {
		Org o = org();
		UUID client = seedClient(o, "Acme");
		UUID project = seedProject(o.id(), o.owner(), "ACTIVE");
		linkProject(o, client, project);
		seedBillingSettings(o, null, null);
		String deleted = idOf(post(o.owner(), o.path("/invoices"), invoice(project)));
		delete(o.owner(), o.path("/invoices/" + deleted)).andExpect(status().isNoContent());
		String id = idOf(post(o.owner(), o.path("/invoices"), invoice(project)));
		post(o.admin(), o.path("/invoices/" + id + "/send"), Map.of()).andExpect(status().isOk())
			.andExpect(jsonPath("$.status").value("SENT"))
			.andExpect(jsonPath("$.number").value(matchesPattern("INV-\\d{4}-0001")))
			.andExpect(jsonPath("$.issueDate").exists())
			.andExpect(jsonPath("$.seller.name").value("Dummy Studio"))
			.andExpect(jsonPath("$.overdue").value(false));
		execute("UPDATE brain.billing_settings SET legal_name = 'Renamed' WHERE organization_id = ?", o.id());
		execute("UPDATE brain.clients SET billing_address = 'New road' WHERE id = ?", client);
		get(o.owner(), o.path("/invoices/" + id)).andExpect(jsonPath("$.seller.name").value("Dummy Studio"))
			.andExpect(jsonPath("$.buyer.address").doesNotExist());
		Map<String, Object> edit = invoice(project);
		edit.remove("projectId");
		edit.put("version", 1);
		put(o.owner(), o.path("/invoices/" + id), edit).andExpect(status().isConflict())
			.andExpect(jsonPath("$.detail").value("Only drafts can be changed."));
		execute("UPDATE brain.invoices SET due_date = current_date - 1 WHERE id = ?::uuid", id);
		get(o.owner(), o.path("/invoices/" + id)).andExpect(jsonPath("$.overdue").value(true));
		get(o.owner(), o.path("/invoices?overdue=true")).andExpect(jsonPath("$.length()").value(1));
		get(o.owner(), o.path("/invoices?status=DRAFT")).andExpect(jsonPath("$.length()").value(0));
		assertThat(audits(o, "INVOICE_SENT")).isEqualTo(1);
	}

	@Test
	void sendingOnAnUnlinkedProjectIsRefused() throws Exception {
		Org o = org();
		UUID client = seedClient(o, "Acme");
		UUID project = seedProject(o.id(), o.owner(), "ACTIVE");
		linkProject(o, client, project);
		String id = idOf(post(o.owner(), o.path("/invoices"), invoice(project)));
		execute("DELETE FROM brain.client_projects WHERE project_id = ?", project);
		post(o.owner(), o.path("/invoices/" + id + "/send"), Map.of()).andExpect(status().isConflict());
	}

	@Test
	void cancellingIsRefusedWhileAPaymentCounts() throws Exception {
		Org o = org();
		UUID client = seedClient(o, "Acme");
		UUID project = seedProject(o.id(), o.owner(), "ACTIVE");
		linkProject(o, client, project);
		String id = idOf(post(o.owner(), o.path("/invoices"), invoice(project)));
		post(o.owner(), o.path("/invoices/" + id + "/cancel"), Map.of("reason", "No")).andExpect(status().isConflict());
		post(o.owner(), o.path("/invoices/" + id + "/send"), Map.of());
		execute("INSERT INTO brain.payments (id, organization_id, client_id, invoice_id, amount, method, received_on, "
				+ "recorded_by) VALUES (?, ?, ?, ?::uuid, 10, 'UPI', current_date, ?)", UUID.randomUUID(), o.id(), client, id,
				o.owner());
		post(o.owner(), o.path("/invoices/" + id + "/cancel"), Map.of("reason", "No")).andExpect(status().isConflict())
			.andExpect(jsonPath("$.detail").value("Void its payments before cancelling this invoice."));
	}

	@Test
	void twoInvoicesSentAtOnceGetDifferentNumbers() throws Exception {
		Org o = org();
		UUID client = seedClient(o, "Acme");
		UUID project = seedProject(o.id(), o.owner(), "ACTIVE");
		linkProject(o, client, project);
		String a = idOf(post(o.owner(), o.path("/invoices"), invoice(project)));
		String b = idOf(post(o.owner(), o.path("/invoices"), invoice(project)));
		ExecutorService pool = Executors.newFixedThreadPool(2);
		try {
			List<Callable<Integer>> sends = List.of(() -> sendStatus(o, a), () -> sendStatus(o, b));
			for (var result : pool.invokeAll(sends)) {
				assertThat(result.get()).isEqualTo(200);
			}
		}
		finally {
			pool.shutdownNow();
		}
		assertThat(countRows("SELECT count(DISTINCT number) FROM brain.invoices WHERE organization_id = ? AND number IS NOT NULL",
				o.id())).isEqualTo(2);
	}

	@Test
	void projectRevenueCountsSentInvoicesOnly() throws Exception {
		Org o = org();
		UUID client = seedClient(o, "Acme");
		UUID project = seedProject(o.id(), o.owner(), "ACTIVE");
		linkProject(o, client, project);
		String sent = idOf(post(o.owner(), o.path("/invoices"), invoice(project)));
		post(o.owner(), o.path("/invoices/" + sent + "/send"), Map.of());
		idOf(post(o.owner(), o.path("/invoices"), invoice(project)));
		String cancelled = idOf(post(o.owner(), o.path("/invoices"), invoice(project)));
		post(o.owner(), o.path("/invoices/" + cancelled + "/send"), Map.of());
		post(o.owner(), o.path("/invoices/" + cancelled + "/cancel"), Map.of("reason", "Duplicate"));
		execute("UPDATE brain.invoices SET amount_paid = 100, status = 'PARTLY_PAID' WHERE id = ?::uuid", sent);
		BillingTotals.ProjectRevenue revenue = orgTx.withOrgContext(o.owner(), o.id(),
				() -> totals.projectRevenue(o.id(), project));
		assertThat(revenue.currency()).isEqualTo("INR");
		assertThat(revenue.invoicedSubtotal()).isEqualByComparingTo(new BigDecimal("1000.00"));
		assertThat(revenue.invoicedTotal()).isEqualByComparingTo(new BigDecimal("1000.00"));
		assertThat(revenue.received()).isEqualByComparingTo(new BigDecimal("100.00"));
	}

	private int sendStatus(Org o, String id) throws Exception {
		return post(o.owner(), o.path("/invoices/" + id + "/send"), Map.of()).andReturn().getResponse().getStatus();
	}

	private static Map<String, Object> invoice(UUID project) {
		Map<String, Object> body = new HashMap<>();
		body.put("projectId", project);
		body.put("currency", "INR");
		body.put("lines", List.of(line("Support", "2", "500")));
		return body;
	}

	@Test
	void aCancelledInvoiceOwesNothing() throws Exception {
		Org o = org();
		UUID client = seedClient(o, "Acme");
		UUID project = seedProject(o.id(), o.owner(), "ACTIVE");
		linkProject(o, client, project);
		UUID contact = seedPortalUser(o, client, "Asha");
		String id = idOf(post(o.owner(), o.path("/invoices"), invoice(project)));
		post(o.owner(), o.path("/invoices/" + id + "/send"), Map.of());
		post(o.owner(), o.path("/invoices/" + id + "/cancel"), Map.of("reason", "Duplicate"));
		get(o.owner(), o.path("/invoices/" + id)).andExpect(jsonPath("$.amountDue").value("0.00"));
		get(contact, "/api/v1/portal/clients/" + client + "/invoices/" + id).andExpect(jsonPath("$.amountDue").value("0.00"))
			.andExpect(jsonPath("$.status").value("CANCELLED"));
	}

	@Test
	void amountsTooLargeForTheDatabaseAreRefusedNotAServerError() throws Exception {
		Org o = org();
		UUID client = seedClient(o, "Acme");
		UUID project = seedProject(o.id(), o.owner(), "ACTIVE");
		linkProject(o, client, project);
		Map<String, Object> huge = invoice(project);
		huge.put("lines", List.of(line("Big", "99999999.99", "999999999999.99")));
		post(o.owner(), o.path("/invoices"), huge).andExpect(status().isUnprocessableContent());
		Map<String, Object> manyBig = invoice(project);
		manyBig.put("lines", java.util.Collections.nCopies(3, line("Big", "1", "500000000000.00")));
		post(o.owner(), o.path("/invoices"), manyBig).andExpect(status().isUnprocessableContent());
	}

	@Test
	void aTaxPercentHasAtMostTwoDecimals() throws Exception {
		Org o = org();
		UUID client = seedClient(o, "Acme");
		UUID project = seedProject(o.id(), o.owner(), "ACTIVE");
		linkProject(o, client, project);
		Map<String, Object> body = invoice(project);
		body.put("taxLabel", "GST");
		body.put("taxPercent", "18.555");
		post(o.owner(), o.path("/invoices"), body).andExpect(status().isUnprocessableContent());
	}

}
