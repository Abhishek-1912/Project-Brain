package com.projectbrain.commercial.api;

import java.math.BigDecimal;
import java.util.Optional;
import java.util.UUID;

/** Contract milestones as the billing module sees them. Must run inside an organization transaction. */
public interface CommercialContracts {

	/** The milestone, locked for update, with its contract's status, client, project and currency. */
	Optional<MilestoneRef> milestone(UUID orgId, UUID contractId, UUID milestoneId);

	void setMilestoneInvoice(UUID orgId, UUID milestoneId, UUID invoiceIdOrNull);

	record MilestoneRef(UUID id, UUID contractId, UUID clientId, UUID projectId, String contractStatus, String title,
			BigDecimal amount, String currency, UUID invoiceId) {
	}

}
