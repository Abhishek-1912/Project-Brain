package com.projectbrain;

import static org.assertj.core.api.Assertions.assertThat;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.get;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.options;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.header;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.status;

import com.projectbrain.agent.api.ModelInfo;
import com.projectbrain.agent.api.ModelPricing;
import com.projectbrain.support.PostgresTestBase;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.ValueSource;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.test.context.SpringBootTest;
import org.springframework.boot.webmvc.test.autoconfigure.AutoConfigureMockMvc;
import org.springframework.test.context.TestPropertySource;
import org.springframework.test.web.servlet.MockMvc;

/** Settings a real deployment depends on: browser access from the app's address, a host health check, and prices. */
@SpringBootTest
@AutoConfigureMockMvc
@TestPropertySource(properties = { "SUPABASE_URL=http://127.0.0.1:1", "APP_CORS_ALLOWED_ORIGINS=https://app.example.com" })
class GoLiveSettingsTest extends PostgresTestBase {

	@Autowired
	private MockMvc mvc;

	@Autowired
	private ModelPricing models;

	@ParameterizedTest
	@ValueSource(strings = { "GET", "POST", "PUT", "PATCH", "DELETE" })
	void browserMayUseEveryMethodTheApiUses(String method) throws Exception {
		mvc.perform(options("/api/v1/organizations/x/budget").header("Origin", "https://app.example.com")
			.header("Access-Control-Request-Method", method)
			.header("Access-Control-Request-Headers", "authorization,content-type"))
			.andExpect(status().isOk())
			.andExpect(header().string("Access-Control-Allow-Origin", "https://app.example.com"));
	}

	@Test
	void otherOriginsAreStillRefused() throws Exception {
		mvc.perform(options("/api/v1/organizations/x/budget").header("Origin", "https://evil.example.com")
			.header("Access-Control-Request-Method", "PUT"))
			.andExpect(status().isForbidden());
	}

	@Test
	void healthIsPublicButNothingElseIs() throws Exception {
		mvc.perform(get("/actuator/health")).andExpect(status().isOk());
		mvc.perform(get("/actuator/info")).andExpect(status().isUnauthorized());
		mvc.perform(get("/api/v1/me")).andExpect(status().isUnauthorized());
	}

	@Test
	void geminiModelsArePricedAndMarkedPaid() {
		ModelInfo flash = models.find("gemini", "gemini-3.8-flash").orElseThrow();
		assertThat(flash.billingTier()).isEqualTo(ModelInfo.BillingTier.PAID);
		assertThat(flash.inputUsdPerMillion()).isEqualByComparingTo("1.50");
		assertThat(flash.outputUsdPerMillion()).isEqualByComparingTo("7.50");
		ModelInfo lite = models.find("gemini", "gemini-3.5-flash-lite").orElseThrow();
		assertThat(lite.billingTier()).isEqualTo(ModelInfo.BillingTier.PAID);
		assertThat(lite.inputUsdPerMillion()).isEqualByComparingTo("0.30");
		assertThat(lite.outputUsdPerMillion()).isEqualByComparingTo("2.50");
	}

}
