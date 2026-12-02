package com.projectbrain;

import static org.assertj.core.api.Assertions.assertThat;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.jsonPath;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.status;

import java.util.Map;

import com.projectbrain.support.CommercialApiTestBase;
import org.junit.jupiter.api.Test;

class ExchangeRateApiTest extends CommercialApiTestBase {

	@Test
	void unsetByDefaultAndReadableByAnAdmin() throws Exception {
		Org o = org();
		get(o.admin(), o.path("/exchange-rate")).andExpect(status().isOk())
			.andExpect(jsonPath("$.usdToInr").value((Object) null))
			.andExpect(jsonPath("$.version").value(0));
		get(o.member(), o.path("/exchange-rate")).andExpect(status().isForbidden());
	}

	@Test
	void onlyTheOwnerSetsItAndEachChangeRecordsTheOldAndNewRate() throws Exception {
		Org o = org();
		put(o.admin(), o.path("/exchange-rate"), Map.of("usdToInr", "83.5", "version", 0)).andExpect(status().isForbidden());
		put(o.owner(), o.path("/exchange-rate"), Map.of("usdToInr", "83.5", "version", 0)).andExpect(status().isOk())
			.andExpect(jsonPath("$.usdToInr").value("83.5000"))
			.andExpect(jsonPath("$.version").value(1));
		put(o.owner(), o.path("/exchange-rate"), Map.of("usdToInr", "84", "version", 1)).andExpect(status().isOk());
		put(o.owner(), o.path("/exchange-rate"), Map.of("usdToInr", "85", "version", 1)).andExpect(status().isConflict());
		assertThat(audits(o, "EXCHANGE_RATE_UPDATED")).isEqualTo(2);
		assertThat(countRows("SELECT count(*) FROM brain.audit_events WHERE organization_id = ? AND action = "
				+ "'EXCHANGE_RATE_UPDATED' AND metadata ->> 'oldRate' = '83.5000' AND metadata ->> 'newRate' = '84.0000'",
				o.id())).isEqualTo(1);
	}

	@Test
	void theRateMustBeAboveZeroAndAtMostTenThousand() throws Exception {
		Org o = org();
		for (String bad : new String[] { "0", "10001", "-5" }) {
			put(o.owner(), o.path("/exchange-rate"), Map.of("usdToInr", bad, "version", 0))
				.andExpect(status().isUnprocessableContent())
				.andExpect(jsonPath("$.detail").value("Give a rate above 0 and up to 10,000."));
		}
	}

}
