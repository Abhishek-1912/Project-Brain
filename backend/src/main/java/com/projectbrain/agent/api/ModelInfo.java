package com.projectbrain.agent.api;

import java.math.BigDecimal;

/** A model an agent may use, with its configured prices. */
public record ModelInfo(String provider, String model, String displayName, BillingTier billingTier,
		BigDecimal inputUsdPerMillion, BigDecimal outputUsdPerMillion, Tier tier) {

	public enum BillingTier {

		FREE, PAID

	}

	/** Which standard agents get this model by default. */
	public enum Tier {

		STRONG, CHEAP

	}

}
