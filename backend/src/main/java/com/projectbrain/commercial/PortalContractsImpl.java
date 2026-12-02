package com.projectbrain.commercial;

import java.util.List;
import java.util.Optional;
import java.util.UUID;

import com.projectbrain.commercial.ContractStore.Contract;
import com.projectbrain.commercial.api.PortalContracts;
import com.projectbrain.plans.api.OrganizationAccess;
import org.springframework.jdbc.core.simple.JdbcClient;
import org.springframework.stereotype.Component;

@Component
class PortalContractsImpl implements PortalContracts {

	private final ContractStore store;

	private final JdbcClient jdbc;

	private final OrganizationAccess orgAccess;

	PortalContractsImpl(ContractStore store, JdbcClient jdbc, OrganizationAccess orgAccess) {
		this.store = store;
		this.jdbc = jdbc;
		this.orgAccess = orgAccess;
	}

	@Override
	public List<PortalContract> contracts(UUID projectIdOrNull) {
		return store.portalList(projectIdOrNull).stream().map(this::view).toList();
	}

	@Override
	public Optional<PortalContract> contract(UUID contractId) {
		return store.portalFind(contractId).map(this::view);
	}

	@Override
	public String decide(UUID contractId, int number, boolean accept, String comment) {
		orgAccess.requirePortalWritable();
		return jdbc.sql("SELECT brain.portal_decide_contract(:id, :number, :accept, :comment)")
			.param("id", contractId)
			.param("number", number)
			.param("accept", accept)
			.param("comment", comment)
			.query(String.class)
			.single();
	}

	private PortalContract view(Contract c) {
		return new PortalContract(c.id(), c.projectId(), c.number(), c.title(), c.startsOn(), c.currency(),
				c.ownershipTerms(), c.confidentialityTerms(), c.paymentTerms(), CommercialViews.money(c.total()),
				c.seller(), c.buyer(), c.status(), c.sentAt(), c.decidedByName(), c.decidedAt(), c.decisionComment(),
				store.milestones(c.id())
					.stream()
					.map(m -> new PortalMilestone(m.position(), m.title(), CommercialViews.money(m.amount()), m.dueOn(),
							m.dueNote()))
					.toList());
	}

}
