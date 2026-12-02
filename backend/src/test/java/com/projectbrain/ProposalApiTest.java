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

class ProposalApiTest extends CommercialApiTestBase {

	@Test
	void aProposalNeedsPricingFromItsOwnOpportunityToBeSent() throws Exception {
		Org o = org();
		UUID client = seedClient(o, "Acme");
		UUID opportunity = seedOpportunity(o, client);
		UUID otherOpportunity = seedOpportunity(o, client);
		String proposal = idOf(post(o.admin(), o.path("/proposals"), proposal(opportunity, null))
			.andExpect(status().isCreated()));
		post(o.admin(), o.path("/proposals/" + proposal + "/send"), Map.of()).andExpect(status().isUnprocessableContent())
			.andExpect(jsonPath("$.detail").value("Add pricing before sending this proposal."));
		String foreignQuote = quote(o, otherOpportunity);
		post(o.admin(), o.path("/proposals"), proposal(opportunity, foreignQuote))
			.andExpect(status().isUnprocessableContent())
			.andExpect(jsonPath("$.detail").value("Choose a quotation from this opportunity."));
		post(o.member(), o.path("/proposals"), proposal(opportunity, null)).andExpect(status().isForbidden());
	}

	@Test
	void sendingAlsoSendsItsDraftQuotation() throws Exception {
		Org o = org();
		UUID opportunity = seedOpportunity(o, seedClient(o, "Acme"));
		String quote = quote(o, opportunity);
		String proposal = idOf(post(o.owner(), o.path("/proposals"), proposal(opportunity, quote)));
		post(o.owner(), o.path("/proposals/" + proposal + "/send"), Map.of()).andExpect(status().isOk())
			.andExpect(jsonPath("$.status").value("SENT"))
			.andExpect(jsonPath("$.quotation.status").value("SENT"))
			.andExpect(jsonPath("$.quotation.number").exists())
			.andExpect(jsonPath("$.deliverables[0]").value("Website"))
			.andExpect(jsonPath("$.timeline[0].name").value("Design"));
		String second = idOf(post(o.owner(), o.path("/proposals"), proposal(opportunity, quote)));
		post(o.owner(), o.path("/proposals/" + second + "/send"), Map.of()).andExpect(status().isConflict());
		assertThat(audits(o, "PROPOSAL_SENT")).isEqualTo(1);
		assertThat(audits(o, "QUOTATION_SENT")).isEqualTo(1);
	}

	@Test
	void theOutcomeIsRecordedOnTheProposalAndItsQuotation() throws Exception {
		Org o = org();
		UUID opportunity = seedOpportunity(o, seedClient(o, "Acme"));
		String quote = quote(o, opportunity);
		String proposal = idOf(post(o.owner(), o.path("/proposals"), proposal(opportunity, quote)));
		post(o.owner(), o.path("/proposals/" + proposal + "/send"), Map.of());
		post(o.owner(), o.path("/quotations/" + quote + "/record-outcome"), Map.of("outcome", "ACCEPTED"))
			.andExpect(status().isConflict())
			.andExpect(jsonPath("$.detail").value("Record the outcome on the proposal that uses this quotation."));
		post(o.owner(), o.path("/proposals/" + proposal + "/record-outcome"), Map.of("outcome", "ACCEPTED"))
			.andExpect(status().isOk())
			.andExpect(jsonPath("$.status").value("ACCEPTED"))
			.andExpect(jsonPath("$.quotation.status").value("ACCEPTED"));
		assertThat(countRows("SELECT count(*) FROM brain.opportunities WHERE id = ? AND stage = 'OPEN'", opportunity))
			.isEqualTo(1);
	}

	@Test
	void reviseAndWithdraw() throws Exception {
		Org o = org();
		UUID opportunity = seedOpportunity(o, seedClient(o, "Acme"));
		String quote = quote(o, opportunity);
		String proposal = idOf(post(o.owner(), o.path("/proposals"), proposal(opportunity, quote)));
		post(o.owner(), o.path("/proposals/" + proposal + "/withdraw"), Map.of()).andExpect(status().isConflict());
		post(o.owner(), o.path("/proposals/" + proposal + "/send"), Map.of());
		String revised = idOf(post(o.owner(), o.path("/proposals/" + proposal + "/revise"), Map.of())
			.andExpect(status().isCreated())
			.andExpect(jsonPath("$.status").value("DRAFT")));
		get(o.owner(), o.path("/proposals/" + proposal)).andExpect(jsonPath("$.status").value("SUPERSEDED"));
		post(o.owner(), o.path("/proposals/" + revised + "/send"), Map.of()).andExpect(status().isOk());
		post(o.owner(), o.path("/proposals/" + revised + "/withdraw"), Map.of()).andExpect(status().isOk())
			.andExpect(jsonPath("$.status").value("WITHDRAWN"));
		Map<String, Object> edit = proposal(opportunity, quote);
		edit.remove("opportunityId");
		edit.put("version", 5);
		put(o.owner(), o.path("/proposals/" + revised), edit).andExpect(status().isConflict())
			.andExpect(jsonPath("$.detail").value("Only drafts can be changed."));
		assertThat(audits(o, "PROPOSAL_REVISED")).isEqualTo(1);
		assertThat(audits(o, "PROPOSAL_WITHDRAWN")).isEqualTo(1);
	}

	private String quote(Org o, UUID opportunity) throws Exception {
		return idOf(post(o.owner(), o.path("/quotations"), quotation(opportunity, List.of(line("Build", "1", "100")))));
	}

	private static Map<String, Object> proposal(UUID opportunity, String quotation) {
		Map<String, Object> body = new HashMap<>();
		body.put("opportunityId", opportunity);
		body.put("quotationId", quotation);
		body.put("title", "Website proposal");
		body.put("scopeSummary", "A small dummy website.");
		body.put("deliverables", List.of("Website", "Admin page"));
		body.put("timeline", List.of(Map.of("name", "Design", "startsOn", "2026-12-10", "endsOn", "2026-12-20")));
		body.put("technicalApproach", "React and Spring.");
		return body;
	}

}
