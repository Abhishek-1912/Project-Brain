package com.projectbrain;

import static org.assertj.core.api.Assertions.assertThat;
import static org.hamcrest.Matchers.hasSize;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.jsonPath;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.status;

import java.util.Map;
import java.util.UUID;

import com.projectbrain.support.CrmApiTestBase;
import org.junit.jupiter.api.Test;

class ConvertLeadApiTest extends CrmApiTestBase {

	@Test
	void convertingCreatesAClientAndMovesTheHistory() throws Exception {
		Org o = org();
		String lead = idOf(post(o.owner(), o.path("/leads"),
				Map.of("companyName", "Acme", "contactName", "Asha", "email", "asha@example.test")));
		post(o.owner(), o.path("/opportunities"), Map.of("leadId", lead, "title", "Website"));
		post(o.owner(), o.path("/follow-ups"), Map.of("leadId", lead, "kind", "CALL", "summary", "Intro"));

		post(o.member(), o.path("/leads/" + lead + "/convert"), Map.of()).andExpect(status().isForbidden());
		String client = idOf(post(o.admin(), o.path("/leads/" + lead + "/convert"), Map.of())
			.andExpect(status().isOk())
			.andExpect(jsonPath("$.name").value("Acme"))
			.andExpect(jsonPath("$.leadId").value(lead)));

		get(o.owner(), o.path("/leads/" + lead)).andExpect(jsonPath("$.lead.status").value("WON"))
			.andExpect(jsonPath("$.lead.clientId").value(client))
			.andExpect(jsonPath("$.opportunities", hasSize(0)))
			.andExpect(jsonPath("$.followUps", hasSize(0)));
		get(o.owner(), o.path("/clients/" + client)).andExpect(jsonPath("$.opportunities", hasSize(1)))
			.andExpect(jsonPath("$.followUps", hasSize(1)))
			.andExpect(jsonPath("$.contacts", hasSize(1)))
			.andExpect(jsonPath("$.contacts[0].name").value("Asha"))
			.andExpect(jsonPath("$.contacts[0].email").value("asha@example.test"));
		assertThat(audits(o, "LEAD_CONVERTED")).isEqualTo(1);

		post(o.owner(), o.path("/leads/" + lead + "/convert"), Map.of()).andExpect(status().isConflict())
			.andExpect(jsonPath("$.detail").value("This lead is already a client."));
	}

	@Test
	void aNameClashOffersRenameOrAttach() throws Exception {
		Org o = org();
		UUID existing = seedClient(o, "Acme");
		String lead = idOf(post(o.owner(), o.path("/leads"), Map.of("companyName", "ACME")));
		post(o.owner(), o.path("/leads/" + lead + "/convert"), Map.of()).andExpect(status().isConflict())
			.andExpect(jsonPath("$.code").value("CLIENT_NAME_TAKEN"));
		post(o.owner(), o.path("/leads/" + lead + "/convert"), Map.of("clientName", "Acme Retail"))
			.andExpect(status().isOk())
			.andExpect(jsonPath("$.name").value("Acme Retail"));

		String second = idOf(post(o.owner(), o.path("/leads"), Map.of("companyName", "Acme")));
		post(o.owner(), o.path("/leads/" + second + "/convert"), Map.of("existingClientId", existing))
			.andExpect(status().isOk())
			.andExpect(jsonPath("$.id").value(existing.toString()));
		get(o.owner(), o.path("/leads/" + second)).andExpect(jsonPath("$.lead.clientId").value(existing.toString()));
		post(o.owner(), o.path("/leads/" + second + "/convert"),
				Map.of("existingClientId", existing, "clientName", "Both"))
			.andExpect(status().isConflict());
	}

	@Test
	void aLeadWithoutAContactNameAddsNoContact() throws Exception {
		Org o = org();
		String lead = idOf(post(o.owner(), o.path("/leads"), Map.of("companyName", "Initech")));
		String client = idOf(post(o.owner(), o.path("/leads/" + lead + "/convert"), Map.of()));
		get(o.owner(), o.path("/clients/" + client)).andExpect(jsonPath("$.contacts", hasSize(0)));
	}

}
