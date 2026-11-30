package com.projectbrain.agent;

import static org.assertj.core.api.Assertions.assertThat;

import java.math.BigDecimal;
import java.util.List;

import com.projectbrain.agent.api.ModelInfo;
import org.junit.jupiter.api.Test;

class ModelCatalogTest {

	private final ModelCatalog catalog = new ModelCatalog(new ModelProperties(List.of(new ModelInfo("groq", "priced",
			"Priced", ModelInfo.BillingTier.PAID, new BigDecimal("0.75"), new BigDecimal("3.75"),
			ModelInfo.Tier.STRONG))));

	@Test
	void costUsesPricesPerMillionTokens() {
		// 200,000 x 0.75 / 1M = 0.15; 100,000 x 3.75 / 1M = 0.375
		assertThat(catalog.cost("groq", "priced", 200_000, 100_000)).isEqualByComparingTo("0.525");
	}

	@Test
	void costKeepsSixDecimalPlaces() {
		assertThat(catalog.cost("groq", "priced", 1, 0)).isEqualTo(new BigDecimal("0.000001"));
	}

	@Test
	void unknownModelCostsNothing() {
		assertThat(catalog.cost("groq", "other", 1_000_000, 1_000_000)).isEqualByComparingTo("0");
		assertThat(catalog.cost(null, null, 5, 5)).isEqualByComparingTo("0");
		assertThat(catalog.find("other", "priced")).isEmpty();
	}

}
