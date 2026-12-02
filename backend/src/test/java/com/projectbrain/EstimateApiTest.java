package com.projectbrain;

import static org.assertj.core.api.Assertions.assertThat;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.jsonPath;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.status;

import java.util.HashMap;
import java.util.Map;
import java.util.UUID;

import com.projectbrain.support.CommercialApiTestBase;
import org.junit.jupiter.api.Test;

class EstimateApiTest extends CommercialApiTestBase {

	@Test
	void aNewProjectHasEmptyEstimates() throws Exception {
		Org o = org();
		UUID project = seedProject(o.id(), o.owner(), "ACTIVE");
		get(o.admin(), o.path("/projects/" + project + "/estimates")).andExpect(status().isOk())
			.andExpect(jsonPath("$.developer").value((Object) null))
			.andExpect(jsonPath("$.version").value(0));
	}

	@Test
	void anAdminSavesTwoOfThreeAndTheThirdStaysEmpty() throws Exception {
		Org o = org();
		UUID project = seedProject(o.id(), o.owner(), "ACTIVE");
		Map<String, Object> body = new HashMap<>();
		body.put("developer", "30000");
		body.put("infrastructure", "2000.50");
		body.put("version", 0);
		put(o.admin(), o.path("/projects/" + project + "/estimates"), body).andExpect(status().isOk())
			.andExpect(jsonPath("$.developer").value("30000.00"))
			.andExpect(jsonPath("$.infrastructure").value("2000.50"))
			.andExpect(jsonPath("$.ai").value((Object) null))
			.andExpect(jsonPath("$.version").value(1));
		put(o.admin(), o.path("/projects/" + project + "/estimates"), body).andExpect(status().isConflict());
		body.put("version", 1);
		body.put("ai", "500");
		put(o.admin(), o.path("/projects/" + project + "/estimates"), body).andExpect(status().isOk())
			.andExpect(jsonPath("$.ai").value("500.00"));
		assertThat(audits(o, "PROJECT_ESTIMATE_UPDATED")).isEqualTo(2);
	}

	@Test
	void rulesAndPermissions() throws Exception {
		Org o = org();
		Org other = org();
		UUID project = seedProject(o.id(), o.owner(), "ACTIVE");
		UUID foreign = seedProject(other.id(), other.owner(), "ACTIVE");
		Map<String, Object> negative = Map.of("developer", "-1", "version", 0);
		put(o.owner(), o.path("/projects/" + project + "/estimates"), negative).andExpect(status().isUnprocessableContent());
		Map<String, Object> ok = Map.of("developer", "10", "version", 0);
		put(o.member(), o.path("/projects/" + project + "/estimates"), ok).andExpect(status().isForbidden());
		get(o.viewer(), o.path("/projects/" + project + "/estimates")).andExpect(status().isForbidden());
		put(o.owner(), o.path("/projects/" + foreign + "/estimates"), ok).andExpect(status().isNotFound());
		get(o.owner(), o.path("/projects/" + foreign + "/estimates")).andExpect(status().isNotFound());
	}

}
