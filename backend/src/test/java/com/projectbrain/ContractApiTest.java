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

class ContractApiTest extends CommercialApiTestBase {

	private record Setup(Org o, UUID client, UUID project, UUID scope) {
	}

	private static Setup setup() throws Exception {
		Org o = org();
		UUID client = seedClient(o, "Acme");
		UUID project = seedProject(o.id(), o.owner(), "ACTIVE");
		linkProject(o, client, project);
		UUID scope = seedScope(o, client, project, 1, "APPROVED", "[]");
		seedBillingSettings(o, "GST", "18.00");
		return new Setup(o, client, project, scope);
	}

	@Test
	void aDraftsTotalIsTheSumOfItsMilestones() throws Exception {
		Setup s = setup();
		post(s.o().admin(), s.o().path("/contracts"), contract(s.project(), s.scope())).andExpect(status().isCreated())
			.andExpect(jsonPath("$.status").value("DRAFT"))
			.andExpect(jsonPath("$.total").value("150000.00"))
			.andExpect(jsonPath("$.clientId").value(s.client().toString()))
			.andExpect(jsonPath("$.milestones[1].position").value(2))
			.andExpect(jsonPath("$.number").doesNotExist());
		post(s.o().member(), s.o().path("/contracts"), contract(s.project(), s.scope())).andExpect(status().isForbidden());
		assertThat(audits(s.o(), "CONTRACT_CREATED")).isEqualTo(1);
	}

	@Test
	void onlyTheOwnerSendsAndTheContractIsFrozen() throws Exception {
		Setup s = setup();
		String id = idOf(post(s.o().admin(), s.o().path("/contracts"), contract(s.project(), s.scope())));
		post(s.o().admin(), s.o().path("/contracts/" + id + "/send"), Map.of()).andExpect(status().isForbidden());
		post(s.o().owner(), s.o().path("/contracts/" + id + "/send"), Map.of()).andExpect(status().isOk())
			.andExpect(jsonPath("$.status").value("SENT"))
			.andExpect(jsonPath("$.number").value(1))
			.andExpect(jsonPath("$.seller.name").value("Dummy Studio"))
			.andExpect(jsonPath("$.buyer.name").value("Acme"))
			.andExpect(jsonPath("$.hasPortalAccess").value(false));
		execute("UPDATE brain.billing_settings SET legal_name = 'Renamed' WHERE organization_id = ?", s.o().id());
		get(s.o().owner(), s.o().path("/contracts/" + id)).andExpect(jsonPath("$.seller.name").value("Dummy Studio"));
		Map<String, Object> edit = contract(s.project(), s.scope());
		edit.remove("projectId");
		edit.put("version", 1);
		put(s.o().owner(), s.o().path("/contracts/" + id), edit).andExpect(status().isConflict())
			.andExpect(jsonPath("$.detail").value("Only drafts can be changed."));
		assertThat(audits(s.o(), "CONTRACT_SENT")).isEqualTo(1);
	}

	@Test
	void sendingNeedsALinkedProjectAnApprovedScopeTermsAndMilestones() throws Exception {
		Setup s = setup();
		UUID unlinked = seedProject(s.o().id(), s.o().owner(), "ACTIVE");
		post(s.o().owner(), s.o().path("/contracts"), contract(unlinked, s.scope())).andExpect(status().isConflict())
			.andExpect(jsonPath("$.detail").value("Link this project to a client first."));
		UUID changes = seedScope(s.o(), s.client(), s.project(), 2, "CHANGES_REQUESTED", "[]");
		post(s.o().owner(), s.o().path("/contracts"), contract(s.project(), changes))
			.andExpect(status().isUnprocessableContent())
			.andExpect(jsonPath("$.detail").value("Choose an approved scope version of this project."));
		Map<String, Object> noTerms = contract(s.project(), s.scope());
		noTerms.remove("paymentTerms");
		String a = idOf(post(s.o().owner(), s.o().path("/contracts"), noTerms));
		post(s.o().owner(), s.o().path("/contracts/" + a + "/send"), Map.of()).andExpect(status().isUnprocessableContent())
			.andExpect(jsonPath("$.detail").value("Fill in ownership, confidentiality and payment terms."));
		Map<String, Object> noMilestones = contract(s.project(), s.scope());
		noMilestones.put("milestones", List.of());
		String b = idOf(post(s.o().owner(), s.o().path("/contracts"), noMilestones));
		post(s.o().owner(), s.o().path("/contracts/" + b + "/send"), Map.of()).andExpect(status().isUnprocessableContent())
			.andExpect(jsonPath("$.detail").value("Add at least one payment milestone."));
	}

	@Test
	void numbersRunPerProjectAndOneContractIsSentAtATime() throws Exception {
		Setup s = setup();
		String first = idOf(post(s.o().owner(), s.o().path("/contracts"), contract(s.project(), s.scope())));
		String second = idOf(post(s.o().owner(), s.o().path("/contracts"), contract(s.project(), s.scope())));
		post(s.o().owner(), s.o().path("/contracts/" + first + "/send"), Map.of()).andExpect(status().isOk());
		post(s.o().owner(), s.o().path("/contracts/" + second + "/send"), Map.of()).andExpect(status().isConflict());
		post(s.o().admin(), s.o().path("/contracts/" + first + "/withdraw"), Map.of()).andExpect(status().isForbidden());
		post(s.o().owner(), s.o().path("/contracts/" + first + "/withdraw"), Map.of()).andExpect(status().isOk())
			.andExpect(jsonPath("$.status").value("WITHDRAWN"));
		post(s.o().owner(), s.o().path("/contracts/" + first + "/withdraw"), Map.of()).andExpect(status().isConflict())
			.andExpect(jsonPath("$.detail").value("Only a sent contract can be withdrawn."));
		post(s.o().owner(), s.o().path("/contracts/" + second + "/send"), Map.of()).andExpect(status().isOk())
			.andExpect(jsonPath("$.number").value(2));
		get(s.o().owner(), s.o().path("/contracts?projectId=" + s.project())).andExpect(jsonPath("$.length()").value(2));
		get(s.o().owner(), s.o().path("/contracts?clientId=" + s.client())).andExpect(jsonPath("$.length()").value(2));
		assertThat(audits(s.o(), "CONTRACT_WITHDRAWN")).isEqualTo(1);
		assertThat(auditsMentioning(s.o(), "Client owns the code")).isZero();
	}

	@Test
	void draftsCanBeEditedAndDeleted() throws Exception {
		Setup s = setup();
		String id = idOf(post(s.o().owner(), s.o().path("/contracts"), contract(s.project(), s.scope())));
		Map<String, Object> edit = contract(s.project(), s.scope());
		edit.remove("projectId");
		edit.put("milestones", List.of(milestone("All", "1000")));
		edit.put("version", 0);
		put(s.o().admin(), s.o().path("/contracts/" + id), edit).andExpect(status().isOk())
			.andExpect(jsonPath("$.total").value("1000.00"))
			.andExpect(jsonPath("$.milestones.length()").value(1));
		delete(s.o().admin(), s.o().path("/contracts/" + id)).andExpect(status().isNoContent());
		get(s.o().owner(), s.o().path("/contracts/" + id)).andExpect(status().isNotFound());
	}

	private static Map<String, Object> contract(UUID project, UUID scope) {
		Map<String, Object> body = new HashMap<>();
		body.put("projectId", project);
		body.put("scopeVersionId", scope);
		body.put("title", "Website build");
		body.put("startsOn", "2026-12-15");
		body.put("currency", "INR");
		body.put("ownershipTerms", "Client owns the code once paid.");
		body.put("confidentialityTerms", "Both keep things private.");
		body.put("paymentTerms", "Pay within 15 days.");
		body.put("milestones", List.of(milestone("Design", "50000"), milestone("Launch", "100000")));
		return body;
	}

	private static Map<String, Object> milestone(String title, String amount) {
		return Map.of("title", title, "amount", amount, "dueNote", "On delivery");
	}

}
