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

class PortalCommercialApiTest extends CommercialApiTestBase {

	private static String portal(UUID client, String rest) {
		return "/api/v1/portal/clients/" + client + rest;
	}

	private record Setup(Org o, UUID client, UUID project, UUID scope, UUID contact) {
	}

	private static Setup setup() throws Exception {
		Org o = org();
		UUID client = seedClient(o, "Acme");
		UUID project = seedProject(o.id(), o.owner(), "ACTIVE");
		linkProject(o, client, project);
		UUID scope = seedScope(o, client, project, 1, "APPROVED", "[]");
		seedBillingSettings(o, "GST", "18.00");
		return new Setup(o, client, project, scope, seedPortalUser(o, client, "Asha"));
	}

	@Test
	void aReadOnlyOrganizationRefusesAPortalDecisionButStillShowsTheContract() throws Exception {
		Setup s = setup();
		String id = sentContract(s);
		execute("INSERT INTO brain.organization_subscriptions (organization_id, plan_key, status) VALUES (?, 'TEAM', 'SUSPENDED')",
				s.o().id());
		get(s.contact(), portal(s.client(), "/contracts/" + id)).andExpect(status().isOk());
		post(s.contact(), portal(s.client(), "/contracts/" + id + "/decision"), Map.of("decision", "ACCEPT", "number", 1))
			.andExpect(status().isForbidden())
			.andExpect(jsonPath("$.code").value("ORGANIZATION_READ_ONLY"))
			.andExpect(jsonPath("$.detail").value(org.hamcrest.Matchers.startsWith("This account is read-only right now. Please contact ")));
	}

	@Test
	void aClientAcceptsASentContract() throws Exception {
		Setup s = setup();
		String id = sentContract(s);
		get(s.contact(), portal(s.client(), "/contracts")).andExpect(status().isOk())
			.andExpect(jsonPath("$.length()").value(1))
			.andExpect(jsonPath("$[0].milestones.length()").value(1));
		get(s.contact(), portal(s.client(), "/contracts/" + id)).andExpect(jsonPath("$.paymentTerms").value("Pay in 15 days."))
			.andExpect(jsonPath("$.seller.name").value("Dummy Studio"));
		post(s.contact(), portal(s.client(), "/contracts/" + id + "/decision"),
				Map.of("decision", "REQUEST_CHANGES", "number", 1))
			.andExpect(status().isUnprocessableContent())
			.andExpect(jsonPath("$.detail").value("Say what needs to change."));
		post(s.contact(), portal(s.client(), "/contracts/" + id + "/decision"), Map.of("decision", "ACCEPT", "number", 2))
			.andExpect(status().isConflict())
			.andExpect(jsonPath("$.detail").value("This contract changed. Reload to see the latest version."));
		post(s.contact(), portal(s.client(), "/contracts/" + id + "/decision"), Map.of("decision", "ACCEPT", "number", 1))
			.andExpect(status().isOk())
			.andExpect(jsonPath("$.status").value("ACCEPTED"))
			.andExpect(jsonPath("$.decidedByName").value("Asha"));
		post(s.o().owner(), portal(s.client(), "/contracts/" + id + "/decision"), Map.of("decision", "ACCEPT", "number", 1))
			.andExpect(status().isNotFound());
		assertThat(countRows("SELECT count(*) FROM brain.audit_events WHERE organization_id = ? AND action = "
				+ "'CONTRACT_ACCEPTED' AND metadata ->> 'source' = 'PORTAL'", s.o().id())).isEqualTo(1);
	}

	@Test
	void aChangesRequestShowsOnClientDecisions() throws Exception {
		Setup s = setup();
		String id = sentContract(s);
		post(s.contact(), portal(s.client(), "/contracts/" + id + "/decision"),
				Map.of("decision", "REQUEST_CHANGES", "number", 1, "comment", "Lower the first milestone"))
			.andExpect(status().isOk())
			.andExpect(jsonPath("$.status").value("CHANGES_REQUESTED"));
		get(s.o().admin(), s.o().path("/client-decisions")).andExpect(jsonPath("$[0].type").value("CONTRACT_CHANGES"))
			.andExpect(jsonPath("$[0].title").value("Contract 1"));
	}

	@Test
	void twoDecisionsAtOnceSaveOnlyOne() throws Exception {
		Setup s = setup();
		String id = sentContract(s);
		UUID second = seedPortalUser(s.o(), s.client(), "Ravi");
		ExecutorService pool = Executors.newFixedThreadPool(2);
		try {
			Callable<Integer> a = () -> decide(s, s.contact(), id);
			Callable<Integer> b = () -> decide(s, second, id);
			List<Integer> statuses = pool.invokeAll(List.of(a, b)).stream().map(PortalCommercialApiTest::get).sorted()
				.toList();
			assertThat(statuses).containsExactly(200, 409);
		}
		finally {
			pool.shutdownNow();
		}
	}

	@Test
	void theClientSeesSentInvoicesWithTheAmountDue() throws Exception {
		Setup s = setup();
		String invoice = sentInvoice(s);
		post(s.o().owner(), s.o().path("/invoices/" + invoice + "/payments"),
				Map.of("amount", "100.00", "method", "UPI", "receivedOn", "2026-12-01", "note", "internal note"));
		get(s.contact(), portal(s.client(), "/invoices")).andExpect(status().isOk())
			.andExpect(jsonPath("$.length()").value(1));
		get(s.contact(), portal(s.client(), "/invoices/" + invoice)).andExpect(status().isOk())
			.andExpect(jsonPath("$.amountDue").value("1080.00"))
			.andExpect(jsonPath("$.status").value("PARTLY_PAID"))
			.andExpect(jsonPath("$.lines[0].description").value("Support"))
			.andExpect(jsonPath("$.payments[0].amount").value("100.00"))
			.andExpect(jsonPath("$.payments[0].note").doesNotExist())
			.andExpect(jsonPath("$.overpaid").doesNotExist())
			.andExpect(jsonPath("$.seller.paymentInstructions").value("Bank: Dummy Bank"));
	}

	private int decide(Setup s, UUID user, String id) throws Exception {
		return post(user, portal(s.client(), "/contracts/" + id + "/decision"), Map.of("decision", "ACCEPT", "number", 1))
			.andReturn()
			.getResponse()
			.getStatus();
	}

	private static int get(Future<Integer> f) {
		try {
			return f.get();
		}
		catch (Exception ex) {
			throw new IllegalStateException(ex);
		}
	}

	private String sentContract(Setup s) throws Exception {
		Map<String, Object> body = new HashMap<>();
		body.put("projectId", s.project());
		body.put("scopeVersionId", s.scope());
		body.put("title", "Website build");
		body.put("currency", "INR");
		body.put("ownershipTerms", "Client owns it.");
		body.put("confidentialityTerms", "Private.");
		body.put("paymentTerms", "Pay in 15 days.");
		body.put("milestones", List.of(Map.of("title", "All", "amount", "1000")));
		String id = idOf(post(s.o().owner(), s.o().path("/contracts"), body));
		post(s.o().owner(), s.o().path("/contracts/" + id + "/send"), Map.of()).andExpect(status().isOk());
		return id;
	}

	private String sentInvoice(Setup s) throws Exception {
		Map<String, Object> body = new HashMap<>();
		body.put("projectId", s.project());
		body.put("currency", "INR");
		body.put("lines", List.of(line("Support", "1", "1000")));
		String id = idOf(post(s.o().owner(), s.o().path("/invoices"), body));
		post(s.o().owner(), s.o().path("/invoices/" + id + "/send"), Map.of()).andExpect(status().isOk());
		return id;
	}

}
