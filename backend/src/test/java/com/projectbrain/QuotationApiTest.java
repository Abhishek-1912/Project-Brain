package com.projectbrain;

import static org.assertj.core.api.Assertions.assertThat;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.jsonPath;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.status;

import java.util.List;
import java.util.Map;
import java.util.UUID;

import com.projectbrain.support.CommercialApiTestBase;
import org.junit.jupiter.api.Test;

class QuotationApiTest extends CommercialApiTestBase {

	@Test
	void totalsAreWorkedOutAndStored() throws Exception {
		Org o = org();
		UUID opportunity = seedOpportunity(o, seedClient(o, "Acme"));
		seedBillingSettings(o, "GST", "18.00");
		post(o.admin(), o.path("/quotations"),
				quotation(opportunity, List.of(line("Design", "2.5", "333.33"), line("Build", "1", "1000"))))
			.andExpect(status().isCreated())
			.andExpect(jsonPath("$.status").value("DRAFT"))
			.andExpect(jsonPath("$.number").doesNotExist())
			.andExpect(jsonPath("$.taxLabel").value("GST"))
			.andExpect(jsonPath("$.lines[0].amount").value("833.33"))
			.andExpect(jsonPath("$.subtotal").value("1833.33"))
			.andExpect(jsonPath("$.taxAmount").value("330.00"))
			.andExpect(jsonPath("$.total").value("2163.33"));
		post(o.member(), o.path("/quotations"), quotation(opportunity, List.of(line("A", "1", "1"))))
			.andExpect(status().isForbidden());
		assertThat(audits(o, "QUOTATION_CREATED")).isEqualTo(1);
	}

	@Test
	void onlyDraftsCanBeChangedAndSendingNumbersThem() throws Exception {
		Org o = org();
		UUID opportunity = seedOpportunity(o, seedClient(o, "Acme"));
		String deleted = idOf(post(o.owner(), o.path("/quotations"), quotation(opportunity, List.of(line("A", "1", "5")))));
		delete(o.owner(), o.path("/quotations/" + deleted)).andExpect(status().isNoContent());
		String id = idOf(post(o.owner(), o.path("/quotations"), quotation(opportunity, List.of(line("A", "1", "5")))));
		Map<String, Object> edit = quotation(opportunity, List.of(line("B", "3", "5")));
		edit.remove("opportunityId");
		edit.put("version", 0);
		put(o.owner(), o.path("/quotations/" + id), edit).andExpect(status().isOk())
			.andExpect(jsonPath("$.total").value("15.00"));
		post(o.owner(), o.path("/quotations/" + id + "/send"), Map.of()).andExpect(status().isOk())
			.andExpect(jsonPath("$.status").value("SENT"))
			.andExpect(jsonPath("$.number").value(org.hamcrest.Matchers.matchesPattern("QUO-\\d{4}-0001")));
		edit.put("version", 2);
		put(o.owner(), o.path("/quotations/" + id), edit).andExpect(status().isConflict())
			.andExpect(jsonPath("$.detail").value("Only drafts can be changed."));
		delete(o.owner(), o.path("/quotations/" + id)).andExpect(status().isConflict());
		assertThat(audits(o, "QUOTATION_SENT")).isEqualTo(1);
		assertThat(audits(o, "QUOTATION_DELETED")).isEqualTo(1);
	}

	@Test
	void reviseSupersedesTheSentQuotation() throws Exception {
		Org o = org();
		UUID opportunity = seedOpportunity(o, seedClient(o, "Acme"));
		String id = idOf(post(o.owner(), o.path("/quotations"), quotation(opportunity, List.of(line("A", "1", "5")))));
		post(o.owner(), o.path("/quotations/" + id + "/revise"), Map.of()).andExpect(status().isConflict());
		post(o.owner(), o.path("/quotations/" + id + "/send"), Map.of()).andExpect(status().isOk());
		post(o.owner(), o.path("/quotations/" + id + "/revise"), Map.of()).andExpect(status().isCreated())
			.andExpect(jsonPath("$.status").value("DRAFT"))
			.andExpect(jsonPath("$.revisedFromId").value(id))
			.andExpect(jsonPath("$.lines[0].description").value("A"));
		get(o.owner(), o.path("/quotations/" + id)).andExpect(jsonPath("$.status").value("SUPERSEDED"));
		get(o.owner(), o.path("/quotations?opportunityId=" + opportunity)).andExpect(jsonPath("$.length()").value(2));
	}

	@Test
	void aPastValidUntilShowsExpired() throws Exception {
		Org o = org();
		UUID opportunity = seedOpportunity(o, seedClient(o, "Acme"));
		Map<String, Object> body = quotation(opportunity, List.of(line("A", "1", "5")));
		body.put("validUntil", "2020-01-01");
		String id = idOf(post(o.owner(), o.path("/quotations"), body));
		get(o.owner(), o.path("/quotations/" + id)).andExpect(jsonPath("$.expired").value(false));
		post(o.owner(), o.path("/quotations/" + id + "/send"), Map.of()).andExpect(jsonPath("$.expired").value(true));
	}

	@Test
	void outcomeIsRecordedOnASentQuotation() throws Exception {
		Org o = org();
		UUID opportunity = seedOpportunity(o, seedClient(o, "Acme"));
		String id = idOf(post(o.owner(), o.path("/quotations"), quotation(opportunity, List.of(line("A", "1", "5")))));
		post(o.owner(), o.path("/quotations/" + id + "/record-outcome"), Map.of("outcome", "ACCEPTED"))
			.andExpect(status().isConflict());
		post(o.owner(), o.path("/quotations/" + id + "/send"), Map.of());
		post(o.owner(), o.path("/quotations/" + id + "/record-outcome"), Map.of("outcome", "MAYBE"))
			.andExpect(status().isUnprocessableContent());
		post(o.owner(), o.path("/quotations/" + id + "/record-outcome"), Map.of("outcome", "REJECTED"))
			.andExpect(status().isOk())
			.andExpect(jsonPath("$.status").value("REJECTED"));
		assertThat(audits(o, "QUOTATION_OUTCOME_RECORDED")).isEqualTo(1);
	}

	@Test
	void anotherOrganizationsOpportunityIsNotFound() throws Exception {
		Org o = org();
		Org other = org();
		UUID foreign = seedOpportunity(other, seedClient(other, "Other"));
		post(o.owner(), o.path("/quotations"), quotation(foreign, List.of(line("A", "1", "5"))))
			.andExpect(status().isNotFound());
	}

}
