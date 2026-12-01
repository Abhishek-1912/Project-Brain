package com.projectbrain.commercial.api;

import java.time.LocalDate;
import java.time.OffsetDateTime;
import java.util.List;
import java.util.Optional;
import java.util.UUID;

import com.projectbrain.billing.api.BillingParties.Party;

/**
 * Contracts as a client contact sees them. Must run inside a portal transaction: reads rely on the portal policies,
 * which show only sent contracts of the current client's linked projects.
 */
public interface PortalContracts {

	List<PortalContract> contracts(UUID projectIdOrNull);

	Optional<PortalContract> contract(UUID contractId);

	/** Calls brain.portal_decide_contract. Returns OK, NOT_FOUND or STALE. */
	String decide(UUID contractId, int number, boolean accept, String comment);

	record PortalContract(UUID id, UUID projectId, Integer number, String title, LocalDate startsOn, String currency,
			String ownershipTerms, String confidentialityTerms, String paymentTerms, String total, Party seller,
			Party buyer, String status, OffsetDateTime sentAt, String decidedByName, OffsetDateTime decidedAt,
			String decisionComment, List<PortalMilestone> milestones) {
	}

	record PortalMilestone(int position, String title, String amount, LocalDate dueOn, String dueNote) {
	}

}
