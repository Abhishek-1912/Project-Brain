package com.projectbrain;

import static org.assertj.core.api.Assertions.assertThat;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.jsonPath;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.status;

import java.util.HashMap;
import java.util.List;
import java.util.Map;
import java.util.UUID;
import java.util.concurrent.Callable;
import java.util.concurrent.ExecutorService;
import java.util.concurrent.Executors;
import java.util.concurrent.Future;

import com.projectbrain.support.CommercialApiTestBase;
import org.junit.jupiter.api.Test;

class PaymentApiTest extends CommercialApiTestBase {

	@Test
	void paymentsMoveTheInvoiceToPartlyPaidThenPaid() throws Exception {
		Org o = org();
		String invoice = sentInvoice(o);
		post(o.admin(), o.path("/invoices/" + invoice + "/payments"), payment("400.00", "UPI")).andExpect(status().isOk())
			.andExpect(jsonPath("$.status").value("PARTLY_PAID"))
			.andExpect(jsonPath("$.amountPaid").value("400.00"))
			.andExpect(jsonPath("$.amountDue").value("600.00"))
			.andExpect(jsonPath("$.payments[0].method").value("UPI"));
		post(o.admin(), o.path("/invoices/" + invoice + "/payments"), payment("600.01", "UPI"))
			.andExpect(status().isUnprocessableContent())
			.andExpect(jsonPath("$.detail").value("This is more than the amount due."));
		post(o.admin(), o.path("/invoices/" + invoice + "/payments"), payment("600.00", "BANK_TRANSFER"))
			.andExpect(status().isOk())
			.andExpect(jsonPath("$.status").value("PAID"))
			.andExpect(jsonPath("$.amountDue").value("0.00"));
		post(o.admin(), o.path("/invoices/" + invoice + "/payments"), payment("1.00", "UPI")).andExpect(status().isConflict())
			.andExpect(jsonPath("$.detail").value("This invoice is not open for payment."));
		post(o.member(), o.path("/invoices/" + invoice + "/payments"), payment("1.00", "UPI"))
			.andExpect(status().isForbidden());
		assertThat(audits(o, "PAYMENT_RECORDED")).isEqualTo(2);
		assertThat(auditsMentioning(o, "UTR-1")).isZero();
	}

	@Test
	void aDraftOrGatewayMethodIsRefused() throws Exception {
		Org o = org();
		UUID client = seedClient(o, "Acme");
		UUID project = seedProject(o.id(), o.owner(), "ACTIVE");
		linkProject(o, client, project);
		String draft = idOf(post(o.owner(), o.path("/invoices"), invoiceBody(project)));
		post(o.owner(), o.path("/invoices/" + draft + "/payments"), payment("1.00", "UPI")).andExpect(status().isConflict());
		post(o.owner(), o.path("/invoices/" + draft + "/payments"), payment("1.00", "GATEWAY"))
			.andExpect(status().isUnprocessableContent());
	}

	@Test
	void voidingThePaymentOnAPaidInvoiceReopensIt() throws Exception {
		Org o = org();
		String invoice = sentInvoice(o);
		post(o.owner(), o.path("/invoices/" + invoice + "/payments"), payment("1000.00", "CASH"));
		String payment = body(get(o.owner(), o.path("/invoices/" + invoice))).get("payments").get(0).get("id").asString();
		post(o.admin(), o.path("/payments/" + payment + "/void"), Map.of("reason", "Typo")).andExpect(status().isForbidden());
		post(o.owner(), o.path("/payments/" + payment + "/void"), Map.of("reason", " ")).andExpect(status().isUnprocessableContent())
			.andExpect(jsonPath("$.detail").value("Give a reason."));
		post(o.owner(), o.path("/payments/" + payment + "/void"), Map.of("reason", "Entered twice")).andExpect(status().isOk())
			.andExpect(jsonPath("$.status").value("SENT"))
			.andExpect(jsonPath("$.amountDue").value("1000.00"))
			.andExpect(jsonPath("$.payments[0].voided").value(true));
		post(o.owner(), o.path("/payments/" + payment + "/void"), Map.of("reason", "Again")).andExpect(status().isConflict());
		assertThat(audits(o, "PAYMENT_VOIDED")).isEqualTo(1);
		assertThat(auditsMentioning(o, "Entered twice")).isZero();
	}

	@Test
	void aGatewayPaymentCannotBeVoided() throws Exception {
		Org o = org();
		String invoice = sentInvoice(o);
		UUID client = UUID.fromString(body(get(o.owner(), o.path("/invoices/" + invoice))).get("clientId").asString());
		UUID payment = UUID.randomUUID();
		execute("INSERT INTO brain.payments (id, organization_id, client_id, invoice_id, amount, method, received_on, "
				+ "gateway, gateway_order_id, gateway_payment_id) VALUES (?, ?, ?, ?::uuid, 10, 'GATEWAY', current_date, "
				+ "'fake', ?, ?)", payment, o.id(), client, invoice, "order_" + payment, "pay_" + payment);
		post(o.owner(), o.path("/payments/" + payment + "/void"), Map.of("reason", "No")).andExpect(status().isConflict())
			.andExpect(jsonPath("$.detail").value("Online payments cannot be voided."));
	}

	@Test
	void twoPaymentsAtOnceCannotExceedTheAmountDue() throws Exception {
		Org o = org();
		String invoice = sentInvoice(o);
		ExecutorService pool = Executors.newFixedThreadPool(2);
		try {
			Callable<Integer> pay = () -> post(o.owner(), o.path("/invoices/" + invoice + "/payments"),
					payment("700.00", "UPI")).andReturn().getResponse().getStatus();
			List<Integer> statuses = pool.invokeAll(List.of(pay, pay)).stream().map(PaymentApiTest::get).sorted().toList();
			assertThat(statuses).containsExactly(200, 422);
		}
		finally {
			pool.shutdownNow();
		}
		get(o.owner(), o.path("/invoices/" + invoice)).andExpect(jsonPath("$.amountPaid").value("700.00"));
	}

	private static int get(Future<Integer> f) {
		try {
			return f.get();
		}
		catch (Exception ex) {
			throw new IllegalStateException(ex);
		}
	}

	private String sentInvoice(Org o) throws Exception {
		UUID client = seedClient(o, "Acme");
		UUID project = seedProject(o.id(), o.owner(), "ACTIVE");
		linkProject(o, client, project);
		String id = idOf(post(o.owner(), o.path("/invoices"), invoiceBody(project)));
		post(o.owner(), o.path("/invoices/" + id + "/send"), Map.of()).andExpect(status().isOk());
		return id;
	}

	private static Map<String, Object> invoiceBody(UUID project) {
		Map<String, Object> body = new HashMap<>();
		body.put("projectId", project);
		body.put("currency", "INR");
		body.put("lines", List.of(line("Support", "1", "1000")));
		return body;
	}

	private static Map<String, Object> payment(String amount, String method) {
		return Map.of("amount", amount, "method", method, "receivedOn", "2026-12-01", "reference", "UTR-1");
	}

	@Test
	void voidingTheSamePaymentTwiceAtOnceRemovesItOnce() throws Exception {
		Org o = org();
		String invoice = sentInvoice(o);
		post(o.owner(), o.path("/invoices/" + invoice + "/payments"), payment("600.00", "UPI")).andExpect(status().isOk());
		post(o.owner(), o.path("/invoices/" + invoice + "/payments"), payment("400.00", "UPI")).andExpect(status().isOk());
		String second = body(get(o.owner(), o.path("/invoices/" + invoice))).get("payments").get(1).get("id").asString();
		ExecutorService pool = Executors.newFixedThreadPool(2);
		try {
			Callable<Integer> voidIt = () -> post(o.owner(), o.path("/payments/" + second + "/void"), Map.of("reason", "Typo"))
				.andReturn().getResponse().getStatus();
			List<Integer> statuses = pool.invokeAll(List.of(voidIt, voidIt)).stream().map(PaymentApiTest::get).sorted().toList();
			assertThat(statuses).containsExactly(200, 409);
		}
		finally {
			pool.shutdownNow();
		}
		get(o.owner(), o.path("/invoices/" + invoice)).andExpect(jsonPath("$.amountPaid").value("600.00"))
			.andExpect(jsonPath("$.status").value("PARTLY_PAID"))
			.andExpect(jsonPath("$.amountDue").value("400.00"));
	}

}
