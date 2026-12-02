package com.projectbrain;

import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.jsonPath;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.status;

import java.util.HashMap;
import java.util.List;
import java.util.Map;
import java.util.UUID;

import com.projectbrain.support.CommercialApiTestBase;
import org.junit.jupiter.api.Test;
import org.springframework.http.MediaType;
import org.springframework.test.web.servlet.request.MockMvcRequestBuilders;

/** With the default gateway "none", online payment is switched off everywhere. */
class PaymentGatewayOffTest extends CommercialApiTestBase {

	@Test
	void theTeamSeesThatOnlinePaymentIsNotSetUp() throws Exception {
		Org o = org();
		get(o.admin(), o.path("/payment-gateway")).andExpect(status().isOk())
			.andExpect(jsonPath("$.configured").value(false))
			.andExpect(jsonPath("$.name").value("none"));
		get(o.member(), o.path("/payment-gateway")).andExpect(status().isForbidden());
	}

	@Test
	void aPaymentOrderIsRefusedWithACode() throws Exception {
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
		post(o.owner(), o.path("/invoices/" + invoice + "/send"), Map.of());
		post(contact, "/api/v1/portal/clients/" + client + "/invoices/" + invoice + "/payment-orders", Map.of())
			.andExpect(status().isServiceUnavailable())
			.andExpect(jsonPath("$.code").value("PAYMENTS_NOT_CONFIGURED"))
			.andExpect(jsonPath("$.detail").value("Online payment is not set up yet."));
	}

	@Test
	void theWebhookIsNotFound() throws Exception {
		mvc.perform(MockMvcRequestBuilders.post("/api/v1/payments/webhooks/razorpay")
			.contentType(MediaType.APPLICATION_JSON)
			.content("{}")).andExpect(status().isNotFound());
	}

}
