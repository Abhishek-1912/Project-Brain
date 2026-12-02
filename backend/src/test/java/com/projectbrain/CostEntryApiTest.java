package com.projectbrain;

import static org.assertj.core.api.Assertions.assertThat;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.jsonPath;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.status;

import java.util.HashMap;
import java.util.Map;
import java.util.UUID;

import com.projectbrain.support.CommercialApiTestBase;
import org.junit.jupiter.api.Test;

class CostEntryApiTest extends CommercialApiTestBase {

	private static Map<String, Object> entry(String kind, String note) {
		Map<String, Object> body = new HashMap<>();
		body.put("incurredOn", "2026-12-01");
		body.put("kind", kind);
		body.put("note", note);
		return body;
	}

	@Test
	void anAdminAddsAndListsAnInfrastructureEntry() throws Exception {
		Org o = org();
		UUID project = seedProject(o.id(), o.owner(), "ACTIVE");
		Map<String, Object> body = entry("INFRASTRUCTURE", "Hosting for December");
		body.put("amount", "500.00");
		post(o.admin(), o.path("/projects/" + project + "/cost-entries"), body).andExpect(status().isCreated())
			.andExpect(jsonPath("$.amount").value("500.00"))
			.andExpect(jsonPath("$.kind").value("INFRASTRUCTURE"))
			.andExpect(jsonPath("$.hours").doesNotExist());
		get(o.admin(), o.path("/projects/" + project + "/cost-entries")).andExpect(jsonPath("$.length()").value(1));
		assertThat(audits(o, "COST_ENTRY_CREATED")).isEqualTo(1);
		assertThat(auditsMentioning(o, "Hosting for December")).isZero();
	}

	@Test
	void hoursTimesRateIsRoundedHalfUpAndKept() throws Exception {
		Org o = org();
		UUID project = seedProject(o.id(), o.owner(), "ACTIVE");
		Map<String, Object> body = entry("DEVELOPER", "Build");
		body.put("hours", "33.33");
		body.put("hourlyRate", "750.50");
		post(o.owner(), o.path("/projects/" + project + "/cost-entries"), body).andExpect(status().isCreated())
			.andExpect(jsonPath("$.amount").value("25014.17"))
			.andExpect(jsonPath("$.hours").value("33.33"))
			.andExpect(jsonPath("$.hourlyRate").value("750.50"));
		get(o.owner(), o.path("/projects/" + project + "/cost-entries")).andExpect(jsonPath("$[0].hours").value("33.33"));
	}

	@Test
	void theRulesGiveTheirExactMessages() throws Exception {
		Org o = org();
		UUID project = seedProject(o.id(), o.owner(), "ACTIVE");
		String path = o.path("/projects/" + project + "/cost-entries");
		Map<String, Object> hoursOnly = entry("DEVELOPER", "Build");
		hoursOnly.put("hours", "2");
		post(o.owner(), path, hoursOnly).andExpect(status().isUnprocessableContent())
			.andExpect(jsonPath("$.detail").value("Give both hours and an hourly rate."));
		Map<String, Object> wrongKind = entry("INFRASTRUCTURE", "Host");
		wrongKind.put("hours", "2");
		wrongKind.put("hourlyRate", "10");
		post(o.owner(), path, wrongKind).andExpect(status().isUnprocessableContent())
			.andExpect(jsonPath("$.detail").value("Hours and rate are for developer time."));
		Map<String, Object> both = entry("DEVELOPER", "Build");
		both.put("hours", "2");
		both.put("hourlyRate", "10");
		both.put("amount", "20");
		post(o.owner(), path, both).andExpect(status().isUnprocessableContent())
			.andExpect(jsonPath("$.detail").value("Give hours and a rate, or an amount, not both."));
		post(o.owner(), path, entry("OTHER", "Nothing")).andExpect(status().isUnprocessableContent())
			.andExpect(jsonPath("$.detail").value("Give an amount, or hours and a rate."));
		Map<String, Object> huge = entry("OTHER", "Huge");
		huge.put("amount", "1000000000000.00");
		post(o.owner(), path, huge).andExpect(status().isUnprocessableContent());
	}

	@Test
	void aMemberAndAViewerAreRefusedAndAnotherOrganizationsProjectIsNotFound() throws Exception {
		Org o = org();
		Org other = org();
		UUID project = seedProject(o.id(), o.owner(), "ACTIVE");
		UUID foreign = seedProject(other.id(), other.owner(), "ACTIVE");
		Map<String, Object> body = entry("OTHER", "Thing");
		body.put("amount", "10");
		for (UUID user : new UUID[] { o.member(), o.viewer() }) {
			get(user, o.path("/projects/" + project + "/cost-entries")).andExpect(status().isForbidden());
			post(user, o.path("/projects/" + project + "/cost-entries"), body).andExpect(status().isForbidden());
		}
		post(o.owner(), o.path("/projects/" + foreign + "/cost-entries"), body).andExpect(status().isNotFound());
		get(o.owner(), o.path("/projects/" + foreign + "/cost-entries")).andExpect(status().isNotFound());
	}

	@Test
	void anEntryIsEditedWithAVersionAndDeleted() throws Exception {
		Org o = org();
		UUID project = seedProject(o.id(), o.owner(), "ACTIVE");
		Map<String, Object> body = entry("OTHER", "Thing");
		body.put("amount", "10");
		String id = idOf(post(o.owner(), o.path("/projects/" + project + "/cost-entries"), body));
		Map<String, Object> edit = entry("OTHER", "Thing");
		edit.put("amount", "25");
		edit.put("version", 0);
		put(o.admin(), o.path("/cost-entries/" + id), edit).andExpect(status().isOk())
			.andExpect(jsonPath("$.amount").value("25.00"))
			.andExpect(jsonPath("$.version").value(1));
		put(o.admin(), o.path("/cost-entries/" + id), edit).andExpect(status().isConflict())
			.andExpect(jsonPath("$.detail").value("The cost entry was changed by someone else. Reload and try again."));
		delete(o.member(), o.path("/cost-entries/" + id)).andExpect(status().isForbidden());
		delete(o.admin(), o.path("/cost-entries/" + id)).andExpect(status().isNoContent());
		get(o.owner(), o.path("/projects/" + project + "/cost-entries")).andExpect(jsonPath("$.length()").value(0));
		delete(o.admin(), o.path("/cost-entries/" + id)).andExpect(status().isNotFound());
		assertThat(audits(o, "COST_ENTRY_UPDATED")).isEqualTo(1);
		assertThat(audits(o, "COST_ENTRY_DELETED")).isEqualTo(1);
	}

}
