package com.projectbrain;

import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.jsonPath;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.status;

import java.util.HashMap;
import java.util.List;
import java.util.Map;
import java.util.UUID;

import com.projectbrain.support.CommercialApiTestBase;
import org.junit.jupiter.api.Test;

/** A portal user sees only their own client's sent contracts, sent invoices and live payments. */
class PortalBillingIsolationTest extends CommercialApiTestBase {

	private static String portal(UUID client, String rest) {
		return "/api/v1/portal/clients/" + client + rest;
	}

	private record Side(Org o, UUID client, UUID project, UUID user) {
	}

	private static Side side(Org o, String name) throws Exception {
		UUID client = seedClient(o, name);
		UUID project = seedProject(o.id(), o.owner(), "ACTIVE");
		linkProject(o, client, project);
		return new Side(o, client, project, seedPortalUser(o, client, "Contact " + name));
	}

	@Test
	void clientACannotSeeClientBsInvoices() throws Exception {
		Org o = org();
		Side a = side(o, "Acme");
		Side b = side(o, "Beta");
		String bInvoice = invoice(b, true);
		get(a.user(), portal(a.client(), "/invoices/" + bInvoice)).andExpect(status().isNotFound());
		get(a.user(), portal(b.client(), "/invoices")).andExpect(status().isNotFound());
		get(a.user(), portal(a.client(), "/invoices")).andExpect(jsonPath("$.length()").value(0));
	}

	@Test
	void draftsAndVoidedPaymentsAreHidden() throws Exception {
		Org o = org();
		Side a = side(o, "Acme");
		String draft = invoice(a, false);
		get(a.user(), portal(a.client(), "/invoices/" + draft)).andExpect(status().isNotFound());
		String sent = invoice(a, true);
		post(o.owner(), o.path("/invoices/" + sent + "/payments"),
				Map.of("amount", "10.00", "method", "UPI", "receivedOn", "2026-12-01"));
		String payment = body(get(o.owner(), o.path("/invoices/" + sent))).get("payments").get(0).get("id").asString();
		post(o.owner(), o.path("/payments/" + payment + "/void"), Map.of("reason", "Typo"));
		get(a.user(), portal(a.client(), "/invoices/" + sent)).andExpect(jsonPath("$.payments.length()").value(0))
			.andExpect(jsonPath("$.amountDue").value("1000.00"));
	}

	@Test
	void anUnlinkedProjectsInvoicesDisappear() throws Exception {
		Org o = org();
		Side a = side(o, "Acme");
		String sent = invoice(a, true);
		execute("DELETE FROM brain.client_projects WHERE project_id = ?", a.project());
		get(a.user(), portal(a.client(), "/invoices")).andExpect(jsonPath("$.length()").value(0));
		get(a.user(), portal(a.client(), "/invoices/" + sent)).andExpect(status().isNotFound());
		get(o.owner(), o.path("/invoices/" + sent)).andExpect(status().isOk());
	}

	@Test
	void aRevokedUserAndATeamMemberAreRefused() throws Exception {
		Org o = org();
		Side a = side(o, "Acme");
		invoice(a, true);
		get(o.owner(), portal(a.client(), "/invoices")).andExpect(status().isNotFound());
		execute("DELETE FROM brain.client_users WHERE user_id = ?", a.user());
		get(a.user(), portal(a.client(), "/invoices")).andExpect(status().isNotFound());
		get(a.user(), portal(a.client(), "/contracts")).andExpect(status().isNotFound());
	}

	private String invoice(Side s, boolean send) throws Exception {
		Map<String, Object> body = new HashMap<>();
		body.put("projectId", s.project());
		body.put("currency", "INR");
		body.put("lines", List.of(line("Support", "1", "1000")));
		String id = idOf(post(s.o().owner(), s.o().path("/invoices"), body));
		if (send) {
			post(s.o().owner(), s.o().path("/invoices/" + id + "/send"), Map.of()).andExpect(status().isOk());
		}
		return id;
	}

}
