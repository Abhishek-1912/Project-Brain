package com.projectbrain.agent.api;

import java.math.BigDecimal;
import java.util.List;
import java.util.Optional;

/** The configured model list. Costs are worked out when usage is recorded, so later price changes leave old runs alone. */
public interface ModelPricing {

	Optional<ModelInfo> find(String provider, String model);

	/** US dollars to six decimal places. A model that is not on the list costs nothing. */
	BigDecimal cost(String provider, String model, long inputTokens, long outputTokens);

	List<ModelInfo> all();

}
