package com.projectbrain;

import static org.assertj.core.api.Assertions.assertThat;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.jsonPath;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.status;

import java.util.HashMap;
import java.util.Map;
import java.util.UUID;

import com.projectbrain.support.CrmApiTestBase;
import org.junit.jupiter.api.Test;

class BillingSettingsApiTest extends CrmApiTestBase {

	@Test
	void defaultsShowBeforeAnythingIsSaved() throws Exception {
		Org o = org();
		get(o.admin(), o.path("/billing-settings")).andExpect(status().isOk())
			.andExpect(jsonPath("$.defaultCurrency").value("INR"))
			.andExpect(jsonPath("$.paymentTermsDays").value(15))
			.andExpect(jsonPath("$.version").value(0));
		get(o.member(), o.path("/billing-settings")).andExpect(status().isForbidden());
	}

	@Test
	void onlyTheOwnerUpdatesSettings() throws Exception {
		Org o = org();
		put(o.admin(), o.path("/billing-settings"), settings(0)).andExpect(status().isForbidden());
		put(o.owner(), o.path("/billing-settings"), settings(0)).andExpect(status().isOk())
			.andExpect(jsonPath("$.legalName").value("Dummy Studio"))
			.andExpect(jsonPath("$.defaultTaxPercent").value("18.00"))
			.andExpect(jsonPath("$.version").value(1));
		put(o.owner(), o.path("/billing-settings"), settings(0)).andExpect(status().isConflict());
		put(o.owner(), o.path("/billing-settings"), settings(1)).andExpect(status().isOk());
		assertThat(audits(o, "BILLING_SETTINGS_UPDATED")).isEqualTo(2);
		assertThat(auditsMentioning(o, "Dummy Studio")).isZero();
	}

	@Test
	void aTaxLabelNeedsAPercent() throws Exception {
		Org o = org();
		Map<String, Object> body = settings(0);
		body.remove("defaultTaxPercent");
		put(o.owner(), o.path("/billing-settings"), body).andExpect(status().isUnprocessableContent());
	}

	@Test
	void clientBillingDetailsSaveAndShow() throws Exception {
		Org o = org();
		UUID client = seedClient(o, "Acme");
		patch(o.owner(), o.path("/clients/" + client), Map.of("name", "Acme", "status", "ACTIVE", "version", 0,
				"billingAddress", "1 Dummy Road", "taxId", "DUMMY-TAX-1"))
			.andExpect(status().isOk())
			.andExpect(jsonPath("$.billingAddress").value("1 Dummy Road"))
			.andExpect(jsonPath("$.taxId").value("DUMMY-TAX-1"));
		get(o.owner(), o.path("/clients/" + client)).andExpect(jsonPath("$.client.taxId").value("DUMMY-TAX-1"));
	}

	private static Map<String, Object> settings(long version) {
		Map<String, Object> body = new HashMap<>();
		body.put("legalName", "Dummy Studio");
		body.put("address", "1 Test Street");
		body.put("taxId", "DUMMY-GST");
		body.put("paymentInstructions", "Bank: Dummy Bank");
		body.put("defaultCurrency", "INR");
		body.put("defaultTaxLabel", "GST");
		body.put("defaultTaxPercent", "18.00");
		body.put("paymentTermsDays", 15);
		body.put("version", version);
		return body;
	}

}
