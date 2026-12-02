package com.projectbrain.commercial;

import java.time.LocalDate;
import java.time.OffsetDateTime;
import java.util.List;
import java.util.UUID;

import com.projectbrain.billing.api.BillingParties.Party;
import com.projectbrain.commercial.ContractStore.Contract;
import com.projectbrain.commercial.ContractStore.Milestone;

/** A contract as the API returns it. Money is sent as strings. */
record ContractView(UUID id, UUID clientId, UUID projectId, UUID scopeVersionId, UUID proposalId, Integer number,
		String title, LocalDate startsOn, String currency, String ownershipTerms, String confidentialityTerms,
		String paymentTerms, String total, Party seller, Party buyer, String status, OffsetDateTime sentAt,
		OffsetDateTime withdrawnAt, String decidedByName, OffsetDateTime decidedAt, String decisionComment,
		List<MilestoneView> milestones, long version) {

	static ContractView of(Contract c, List<Milestone> milestones) {
		return new ContractView(c.id(), c.clientId(), c.projectId(), c.scopeVersionId(), c.proposalId(), c.number(),
				c.title(), c.startsOn(), c.currency(), c.ownershipTerms(), c.confidentialityTerms(), c.paymentTerms(),
				CommercialViews.money(c.total()), c.seller(), c.buyer(), c.status(), c.sentAt(), c.withdrawnAt(),
				c.decidedByName(), c.decidedAt(), c.decisionComment(),
				milestones.stream().map(MilestoneView::of).toList(), c.version());
	}

	record MilestoneView(UUID id, int position, String title, String amount, LocalDate dueOn, String dueNote,
			UUID invoiceId) {

		static MilestoneView of(Milestone m) {
			return new MilestoneView(m.id(), m.position(), m.title(), CommercialViews.money(m.amount()), m.dueOn(),
					m.dueNote(), m.invoiceId());
		}

	}

}
