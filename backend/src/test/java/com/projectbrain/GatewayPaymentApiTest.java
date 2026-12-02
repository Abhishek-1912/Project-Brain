package com.projectbrain;

import static org.assertj.core.api.Assertions.assertThat;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.jsonPath;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.status;

import java.util.HashMap;
import java.util.List;
import java.util.Map;
import java.util.UUID;

import com.projectbrain.support.CommercialApiTestBase;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.extension.ExtendWith;
import org.springframework.boot.test.system.CapturedOutput;
import org.springframework.boot.test.system.OutputCaptureExtension;
import org.springframework.http.MediaType;
import org.springframework.test.context.TestPropertySource;
import org.springframework.test.web.servlet.ResultActions;
import org.springframework.test.web.servlet.request.MockMvcRequestBuilders;

/** Online payment through the test-only fake gateway. */
@TestPropertySource(properties = "payments.gateway=fake")
@ExtendWith(OutputCaptureExtension.class)
class GatewayPaymentApiTest extends CommercialApiTestBase {

	private record Setup(Org o, UUID client, UUID contact, String invoice) {

		String portal(String rest) {
			return "/api/v1/portal/clients/" + client + "/invoices/" + invoice + rest;
		}

	}

	private Setup setup() throws Exception {
		Org o = org();
		UUID client = seedClient(o, "Acme");
		UUID project = seedProject(o.id(), o.owner(), "ACTIVE");
		linkProject(o, client, project);
		UUID contact = seedPortalUser(o, client, "Asha");
		Map<String, Object> body = new HashMap<>();
		body.put("projectId", project);
		body.put("currency", "INR");
		body.put("lines", List.of(line("Support", "1", "1000")));
		String invoice = idOf(post(o.owner(), o.path("/invoices"), body));
		post(o.owner(), o.path("/invoices/" + invoice + "/send"), Map.of()).andExpect(status().isOk());
		return new Setup(o, client, contact, invoice);
	}

	@Test
	void aConfirmedCheckoutRecordsThePaymentOnce(CapturedOutput output) throws Exception {
		Setup s = setup();
		get(s.o().owner(), s.o().path("/payment-gateway")).andExpect(jsonPath("$.configured").value(true));
		String order = order(s).andExpect(status().isOk())
			.andExpect(jsonPath("$.amount").value("1000.00"))
			.andExpect(jsonPath("$.publicKeyId").value("fake_public_key"))
			.andReturn()
			.getResponse()
			.getContentAsString();
		String gatewayOrder = json.readTree(order).get("gatewayOrderId").asString();
		String payment = "pay_" + UUID.randomUUID();
		confirm(s, gatewayOrder, payment, "wrong").andExpect(status().isUnprocessableContent())
			.andExpect(jsonPath("$.detail").value("The payment could not be verified."));
		confirm(s, gatewayOrder, payment, "ok:" + gatewayOrder + ":" + payment).andExpect(status().isOk())
			.andExpect(jsonPath("$.status").value("PAID"))
			.andExpect(jsonPath("$.amountDue").value("0.00"));
		confirm(s, gatewayOrder, payment, "ok:" + gatewayOrder + ":" + payment).andExpect(status().isOk());
		webhook(gatewayOrder, payment, "1000.00", "ok").andExpect(status().isOk());
		assertThat(countRows("SELECT count(*) FROM brain.payments WHERE gateway_payment_id = ?", payment)).isEqualTo(1);
		assertThat(countRows("SELECT count(*) FROM brain.audit_events WHERE organization_id = ? AND action = "
				+ "'GATEWAY_PAYMENT_RECORDED' AND actor_id = ? AND metadata ->> 'source' = 'GATEWAY'", s.o().id(), s.contact()))
			.isEqualTo(1);
		get(s.o().admin(), s.o().path("/client-decisions")).andExpect(jsonPath("$[0].type").value("ONLINE_PAYMENT"));
		assertThat(output.getAll()).doesNotContain("ok:" + gatewayOrder);
	}

	@Test
	void aWebhookAloneRecordsThePayment() throws Exception {
		Setup s = setup();
		String gatewayOrder = gatewayOrder(s);
		String payment = "pay_" + UUID.randomUUID();
		webhook(gatewayOrder, payment, "1000.00", "bad").andExpect(status().isBadRequest());
		webhook(gatewayOrder, payment, "1000.00", "ok").andExpect(status().isOk());
		get(s.o().owner(), s.o().path("/invoices/" + s.invoice())).andExpect(jsonPath("$.status").value("PAID"));
		mvc.perform(MockMvcRequestBuilders.post("/api/v1/payments/webhooks/razorpay")
			.contentType(MediaType.APPLICATION_JSON)
			.content("{}")).andExpect(status().isNotFound());
	}

	@Test
	void aPaymentAfterAManualOneShowsOverpaid() throws Exception {
		Setup s = setup();
		String gatewayOrder = gatewayOrder(s);
		post(s.o().owner(), s.o().path("/invoices/" + s.invoice() + "/payments"),
				Map.of("amount", "1000.00", "method", "UPI", "receivedOn", "2026-12-01"))
			.andExpect(status().isOk());
		String payment = "pay_" + UUID.randomUUID();
		confirm(s, gatewayOrder, payment, "ok:" + gatewayOrder + ":" + payment).andExpect(status().isOk());
		get(s.o().owner(), s.o().path("/invoices/" + s.invoice())).andExpect(jsonPath("$.status").value("PAID"))
			.andExpect(jsonPath("$.overpaid").value(true))
			.andExpect(jsonPath("$.amountPaid").value("2000.00"));
	}

	@Test
	void ordersAreRefusedForAnotherClientsOrACancelledInvoice() throws Exception {
		Setup a = setup();
		Setup b = setup();
		post(a.contact(), "/api/v1/portal/clients/" + a.client() + "/invoices/" + b.invoice() + "/payment-orders", Map.of())
			.andExpect(status().isNotFound());
		post(a.o().owner(), a.o().path("/invoices/" + a.invoice() + "/cancel"), Map.of("reason", "Duplicate"));
		order(a).andExpect(status().isNotFound());
	}

	private String gatewayOrder(Setup s) throws Exception {
		return json.readTree(order(s).andReturn().getResponse().getContentAsString()).get("gatewayOrderId").asString();
	}

	private ResultActions order(Setup s) throws Exception {
		return post(s.contact(), s.portal("/payment-orders"), Map.of());
	}

	private ResultActions confirm(Setup s, String gatewayOrder, String payment, String signature) throws Exception {
		return post(s.contact(), s.portal("/payment-orders/" + gatewayOrder + "/confirm"),
				Map.of("gatewayPaymentId", payment, "signature", signature));
	}

	private ResultActions webhook(String gatewayOrder, String payment, String amount, String signature)
			throws Exception {
		return mvc.perform(MockMvcRequestBuilders.post("/api/v1/payments/webhooks/fake")
			.header("X-Fake-Signature", signature)
			.contentType(MediaType.APPLICATION_JSON)
			.content(json.writeValueAsString(Map.of("orderId", gatewayOrder, "paymentId", payment, "amount", amount))));
	}

	@Test
	void aPaymentAfterTheInvoiceWasCancelledIsFlaggedToTheTeam() throws Exception {
		Setup s = setup();
		String gatewayOrder = gatewayOrder(s);
		post(s.o().owner(), s.o().path("/invoices/" + s.invoice() + "/cancel"), Map.of("reason", "Sent twice"))
			.andExpect(status().isOk());
		String payment = "pay_" + UUID.randomUUID();
		confirm(s, gatewayOrder, payment, "ok:" + gatewayOrder + ":" + payment).andExpect(status().isOk());
		get(s.o().owner(), s.o().path("/invoices/" + s.invoice())).andExpect(jsonPath("$.status").value("CANCELLED"))
			.andExpect(jsonPath("$.overpaid").value(true))
			.andExpect(jsonPath("$.amountDue").value("0.00"));
	}

	@Test
	void aWebhookWithTheWrongAmountRecordsNothing() throws Exception {
		Setup s = setup();
		String gatewayOrder = gatewayOrder(s);
		String payment = "pay_" + UUID.randomUUID();
		webhook(gatewayOrder, payment, "999.00", "ok").andExpect(status().isOk());
		assertThat(countRows("SELECT count(*) FROM brain.payments WHERE gateway_payment_id = ?", payment)).isZero();
		get(s.o().owner(), s.o().path("/invoices/" + s.invoice())).andExpect(jsonPath("$.status").value("SENT"));
	}

	@Test
	void aPaymentOrderForAnUnlinkedProjectIsRefused() throws Exception {
		Setup s = setup();
		execute("DELETE FROM brain.client_projects WHERE client_id = ?", s.client());
		order(s).andExpect(status().isNotFound());
	}

}
