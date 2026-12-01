package com.projectbrain;

import static org.assertj.core.api.Assertions.assertThat;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.jsonPath;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.status;

import java.util.HashMap;
import java.util.Map;
import java.util.UUID;

import com.projectbrain.support.CrmApiTestBase;
import org.junit.jupiter.api.Test;

class OpportunityApiTest extends CrmApiTestBase {

	@Test
	void anOpportunityBelongsToALeadOrAClient() throws Exception {
		Org o = org();
		String lead = idOf(post(o.owner(), o.path("/leads"), Map.of("companyName", "Acme")));
		UUID client = seedClient(o, "Globex");
		post(o.owner(), o.path("/opportunities"), Map.of("title", "Website"))
			.andExpect(status().isUnprocessableContent())
			.andExpect(jsonPath("$.detail").value("Choose a lead or a client."));
		post(o.owner(), o.path("/opportunities"), Map.of("title", "Website", "leadId", lead, "clientId", client))
			.andExpect(status().isUnprocessableContent());
		post(o.member(), o.path("/opportunities"), Map.of("title", "Website", "leadId", lead))
			.andExpect(status().isForbidden());
		post(o.owner(), o.path("/opportunities"), Map.of("title", "Website", "leadId", UUID.randomUUID()))
			.andExpect(status().isNotFound());
		post(o.admin(), o.path("/opportunities"),
				Map.of("title", "Website", "clientId", client, "estimatedValue", 250000, "expectedCloseDate", "2027-01-31"))
			.andExpect(status().isCreated())
			.andExpect(jsonPath("$.currency").value("INR"))
			.andExpect(jsonPath("$.stage").value("OPEN"))
			.andExpect(jsonPath("$.estimatedValue").value(250000.0));
		assertThat(audits(o, "OPPORTUNITY_CREATED")).isEqualTo(1);
	}

	@Test
	void onlyAClientsOpportunityLinksOneOfItsProjects() throws Exception {
		Org o = org();
		UUID client = seedClient(o, "Globex");
		UUID linked = seedProject(o.id(), o.owner(), "ACTIVE");
		UUID unlinked = seedProject(o.id(), o.owner(), "ACTIVE");
		linkProject(o, client, linked);
		String lead = idOf(post(o.owner(), o.path("/leads"), Map.of("companyName", "Acme")));
		post(o.owner(), o.path("/opportunities"), Map.of("title", "Site", "leadId", lead, "projectId", linked))
			.andExpect(status().isUnprocessableContent())
			.andExpect(jsonPath("$.detail").value("Link this project to the same client first."));
		post(o.owner(), o.path("/opportunities"), Map.of("title", "Site", "clientId", client, "projectId", unlinked))
			.andExpect(status().isUnprocessableContent());
		post(o.owner(), o.path("/opportunities"), Map.of("title", "Site", "clientId", client, "projectId", linked))
			.andExpect(status().isCreated())
			.andExpect(jsonPath("$.projectId").value(linked.toString()));
	}

	@Test
	void opportunitiesAreEditedWithTheirVersion() throws Exception {
		Org o = org();
		UUID client = seedClient(o, "Globex");
		String id = idOf(post(o.owner(), o.path("/opportunities"), Map.of("title", "Site", "clientId", client)));
		Map<String, Object> edit = new HashMap<>(Map.of("title", "Shop", "stage", "WON", "currency", "USD", "version", 0));
		patch(o.owner(), o.path("/opportunities/" + id), edit).andExpect(status().isOk())
			.andExpect(jsonPath("$.stage").value("WON"))
			.andExpect(jsonPath("$.currency").value("USD"));
		patch(o.owner(), o.path("/opportunities/" + id), edit).andExpect(status().isConflict());
		edit.put("version", 1);
		edit.put("currency", "rupees");
		patch(o.owner(), o.path("/opportunities/" + id), edit).andExpect(status().isUnprocessableContent());
		assertThat(audits(o, "OPPORTUNITY_UPDATED")).isEqualTo(1);
	}

}
