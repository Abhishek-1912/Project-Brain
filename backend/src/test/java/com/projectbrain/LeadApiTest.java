package com.projectbrain;

import static org.assertj.core.api.Assertions.assertThat;
import static org.hamcrest.Matchers.hasSize;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.jsonPath;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.status;

import java.util.HashMap;
import java.util.Map;

import com.projectbrain.support.CrmApiTestBase;
import org.junit.jupiter.api.Test;

class LeadApiTest extends CrmApiTestBase {

	@Test
	void onlyOwnersAndAdminsSeeLeads() throws Exception {
		Org o = org();
		get(o.member(), o.path("/leads")).andExpect(status().isForbidden());
		get(o.viewer(), o.path("/leads")).andExpect(status().isForbidden());
		get(o.outsider(), o.path("/leads")).andExpect(status().isNotFound());
		post(o.member(), o.path("/leads"), Map.of("companyName", "Acme")).andExpect(status().isForbidden());
		get(o.admin(), o.path("/leads")).andExpect(status().isOk());
	}

	@Test
	void leadsAreCreatedListedAndFiltered() throws Exception {
		Org o = org();
		post(o.admin(), o.path("/leads"), Map.of("companyName", "  Acme  ", "contactName", "Asha", "email",
				"asha@example.test", "source", "Referral"))
			.andExpect(status().isCreated())
			.andExpect(jsonPath("$.companyName").value("Acme"))
			.andExpect(jsonPath("$.status").value("NEW"))
			.andExpect(jsonPath("$.version").value(0));
		String other = idOf(post(o.owner(), o.path("/leads"), Map.of("companyName", "Globex")));
		patch(o.owner(), o.path("/leads/" + other), edit("Globex", "CONTACTED", null, 0)).andExpect(status().isOk());

		get(o.owner(), o.path("/leads")).andExpect(jsonPath("$", hasSize(2)));
		get(o.owner(), o.path("/leads?status=CONTACTED")).andExpect(jsonPath("$", hasSize(1)))
			.andExpect(jsonPath("$[0].companyName").value("Globex"));
		post(o.owner(), o.path("/leads"), Map.of("companyName", " ")).andExpect(status().isUnprocessableContent());
		post(o.owner(), o.path("/leads"), Map.of("companyName", "Initech", "email", "nope"))
			.andExpect(status().isUnprocessableContent())
			.andExpect(jsonPath("$.detail").value("Enter a valid email address."));
	}

	@Test
	void aLostLeadNeedsAReason() throws Exception {
		Org o = org();
		String id = idOf(post(o.owner(), o.path("/leads"), Map.of("companyName", "Acme")));
		patch(o.owner(), o.path("/leads/" + id), edit("Acme", "LOST", null, 0))
			.andExpect(status().isUnprocessableContent())
			.andExpect(jsonPath("$.detail").value("Give a reason for losing this lead."));
		patch(o.owner(), o.path("/leads/" + id), edit("Acme", "LOST", "Chose another vendor", 0))
			.andExpect(status().isOk())
			.andExpect(jsonPath("$.lostReason").value("Chose another vendor"));
		patch(o.owner(), o.path("/leads/" + id), edit("Acme", "QUALIFIED", "ignored", 1))
			.andExpect(status().isOk())
			.andExpect(jsonPath("$.lostReason").doesNotExist());
	}

	@Test
	void aLeadIsWonOnlyByConverting() throws Exception {
		Org o = org();
		String id = idOf(post(o.owner(), o.path("/leads"), Map.of("companyName", "Acme")));
		patch(o.owner(), o.path("/leads/" + id), edit("Acme", "WON", null, 0))
			.andExpect(status().isUnprocessableContent())
			.andExpect(jsonPath("$.detail").value("Use Convert to client to win a lead."));
	}

	@Test
	void aStaleEditIsRefused() throws Exception {
		Org o = org();
		String id = idOf(post(o.owner(), o.path("/leads"), Map.of("companyName", "Acme")));
		patch(o.owner(), o.path("/leads/" + id), edit("Acme 2", "NEW", null, 0)).andExpect(status().isOk());
		patch(o.admin(), o.path("/leads/" + id), edit("Acme 3", "NEW", null, 0)).andExpect(status().isConflict());
	}

	@Test
	void theOwnerMustBeAMember() throws Exception {
		Org o = org();
		Map<String, Object> body = new HashMap<>(Map.of("companyName", "Acme", "ownerUserId", o.outsider()));
		post(o.owner(), o.path("/leads"), body).andExpect(status().isUnprocessableContent())
			.andExpect(jsonPath("$.detail").value("The owner must be a member of the organization."));
		body.put("ownerUserId", o.member());
		post(o.owner(), o.path("/leads"), body).andExpect(status().isCreated());
	}

	@Test
	void leadChangesAreAuditedWithoutPersonalDetails() throws Exception {
		Org o = org();
		String id = idOf(post(o.owner(), o.path("/leads"), Map.of("companyName", "Acme", "email", "asha@example.test",
				"phone", "+91 90000 00000", "notes", "Secret budget")));
		patch(o.owner(), o.path("/leads/" + id), edit("Acme", "CONTACTED", null, 0)).andExpect(status().isOk());
		assertThat(audits(o, "LEAD_CREATED")).isEqualTo(1);
		assertThat(audits(o, "LEAD_UPDATED")).isEqualTo(1);
		assertThat(auditsMentioning(o, "asha@")).isZero();
		assertThat(auditsMentioning(o, "90000")).isZero();
		assertThat(auditsMentioning(o, "Secret")).isZero();
	}

	@Test
	void theLeadPageShowsOpportunitiesAndFollowUps() throws Exception {
		Org o = org();
		String id = idOf(post(o.owner(), o.path("/leads"), Map.of("companyName", "Acme")));
		post(o.owner(), o.path("/opportunities"), Map.of("leadId", id, "title", "Website"))
			.andExpect(status().isCreated());
		post(o.owner(), o.path("/follow-ups"), Map.of("leadId", id, "kind", "CALL", "summary", "Intro call"))
			.andExpect(status().isCreated());
		get(o.owner(), o.path("/leads/" + id)).andExpect(status().isOk())
			.andExpect(jsonPath("$.lead.companyName").value("Acme"))
			.andExpect(jsonPath("$.opportunities", hasSize(1)))
			.andExpect(jsonPath("$.followUps", hasSize(1)));
	}

	private static Map<String, Object> edit(String company, String status, String lostReason, long version) {
		Map<String, Object> body = new HashMap<>();
		body.put("companyName", company);
		body.put("status", status);
		body.put("lostReason", lostReason);
		body.put("version", version);
		return body;
	}

}
