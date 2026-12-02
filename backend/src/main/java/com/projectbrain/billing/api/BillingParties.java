package com.projectbrain.billing.api;

import java.math.BigDecimal;
import java.util.UUID;

/** The seller and buyer details copied into a document when it is sent. Must run inside an organization transaction. */
public interface BillingParties {

	Party seller(UUID orgId);

	Party buyer(UUID orgId, UUID clientId);

	/** The default currency, tax and payment terms for new documents. */
	Defaults defaults(UUID orgId);

	record Party(String name, String address, String taxId, String paymentInstructions) {
	}

	record Defaults(String currency, String taxLabel, BigDecimal taxPercent, int paymentTermsDays) {
	}

}
