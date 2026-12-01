package com.projectbrain.billing.api;

import java.util.UUID;

/** The seller and buyer details copied into a document when it is sent. Must run inside an organization transaction. */
public interface BillingParties {

	Party seller(UUID orgId);

	Party buyer(UUID orgId, UUID clientId);

	record Party(String name, String address, String taxId, String paymentInstructions) {
	}

}
