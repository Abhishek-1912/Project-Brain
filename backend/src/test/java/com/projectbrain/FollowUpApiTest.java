package com.projectbrain;

import static org.assertj.core.api.Assertions.assertThat;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.jsonPath;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.status;

import java.util.Map;
import java.util.UUID;

import com.projectbrain.support.CrmApiTestBase;
import org.junit.jupiter.api.Test;

class FollowUpApiTest extends CrmApiTestBase {

	@Test
	void followUpsAreLoggedAndCannotBeChanged() throws Exception {
		Org o = org();
		String lead = idOf(post(o.owner(), o.path("/leads"), Map.of("companyName", "Acme")));
		post(o.viewer(), o.path("/follow-ups"), Map.of("leadId", lead, "kind", "CALL", "summary", "Hi"))
			.andExpect(status().isForbidden());
		String id = idOf(post(o.admin(), o.path("/follow-ups"),
				Map.of("leadId", lead, "kind", "MEETING", "summary", "Demo went well", "nextFollowUpOn", "2026-12-10"))
			.andExpect(status().isCreated())
			.andExpect(jsonPath("$.kind").value("MEETING"))
			.andExpect(jsonPath("$.happenedAt").isNotEmpty()));
		patch(o.owner(), o.path("/follow-ups/" + id), Map.of("summary", "Changed"))
			.andExpect(status().isMethodNotAllowed());
		delete(o.owner(), o.path("/follow-ups/" + id)).andExpect(status().isMethodNotAllowed());
		post(o.owner(), o.path("/follow-ups"), Map.of("leadId", lead, "kind", "LUNCH", "summary", "Hi"))
			.andExpect(status().isUnprocessableContent());
		post(o.owner(), o.path("/follow-ups"), Map.of("leadId", lead, "kind", "CALL", "summary", " "))
			.andExpect(status().isUnprocessableContent());
		assertThat(audits(o, "FOLLOW_UP_LOGGED")).isEqualTo(1);
		assertThat(auditsMentioning(o, "Demo")).isZero();
	}

	@Test
	void anOpportunityMustBelongToTheSameLeadOrClient() throws Exception {
		Org o = org();
		String lead = idOf(post(o.owner(), o.path("/leads"), Map.of("companyName", "Acme")));
		UUID client = seedClient(o, "Globex");
		String clientDeal = idOf(post(o.owner(), o.path("/opportunities"), Map.of("title", "Site", "clientId", client)));
		post(o.owner(), o.path("/follow-ups"),
				Map.of("leadId", lead, "opportunityId", clientDeal, "kind", "NOTE", "summary", "Mixed up"))
			.andExpect(status().isUnprocessableContent())
			.andExpect(jsonPath("$.detail").value("The opportunity belongs to another lead or client."));
		post(o.owner(), o.path("/follow-ups"),
				Map.of("clientId", client, "opportunityId", clientDeal, "kind", "NOTE", "summary", "Sent quote"))
			.andExpect(status().isCreated());
	}

	@Test
	void theLeadsListShowsTheNextFollowUpFromTheLatestEntry() throws Exception {
		Org o = org();
		String lead = idOf(post(o.owner(), o.path("/leads"), Map.of("companyName", "Acme")));
		post(o.owner(), o.path("/follow-ups"),
				Map.of("leadId", lead, "kind", "CALL", "summary", "First", "nextFollowUpOn", "2026-12-05"));
		get(o.owner(), o.path("/leads")).andExpect(jsonPath("$[0].nextFollowUpOn").value("2026-12-05"));
		post(o.owner(), o.path("/follow-ups"), Map.of("leadId", lead, "kind", "EMAIL", "summary", "Sent deck",
				"nextFollowUpOn", "2026-12-12"));
		get(o.owner(), o.path("/leads")).andExpect(jsonPath("$[0].nextFollowUpOn").value("2026-12-12"));
		post(o.owner(), o.path("/follow-ups"), Map.of("leadId", lead, "kind", "NOTE", "summary", "Signed"));
		get(o.owner(), o.path("/leads")).andExpect(jsonPath("$[0].nextFollowUpOn").doesNotExist());
	}

}
