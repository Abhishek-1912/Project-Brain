package com.projectbrain.commercial;

import java.util.Optional;
import java.util.UUID;

import com.projectbrain.commercial.api.CommercialContracts;
import org.springframework.stereotype.Component;

@Component
class CommercialContractsImpl implements CommercialContracts {

	private final ContractStore store;

	CommercialContractsImpl(ContractStore store) {
		this.store = store;
	}

	@Override
	public Optional<MilestoneRef> milestone(UUID orgId, UUID contractId, UUID milestoneId) {
		return store.milestone(orgId, contractId, milestoneId)
			.map(m -> new MilestoneRef(m.id(), m.contractId(), m.clientId(), m.projectId(), m.contractStatus(),
					m.title(), m.amount(), m.currency(), m.invoiceId()));
	}

	@Override
	public void setMilestoneInvoice(UUID orgId, UUID milestoneId, UUID invoiceIdOrNull) {
		store.setMilestoneInvoice(orgId, milestoneId, invoiceIdOrNull);
	}

}
