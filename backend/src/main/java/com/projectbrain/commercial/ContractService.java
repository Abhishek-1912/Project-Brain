package com.projectbrain.commercial;

import java.util.List;
import java.util.Map;
import java.util.UUID;

import com.projectbrain.audit.api.AuditLog;
import com.projectbrain.billing.api.Money;
import com.projectbrain.billing.api.BillingParties;
import com.projectbrain.commercial.ContractStore.Contract;
import com.projectbrain.commercial.ContractStore.Fields;
import com.projectbrain.crm.api.ClientDirectory;
import com.projectbrain.crm.api.ClientDirectory.ClientRef;
import com.projectbrain.identity.api.CurrentUserProvider;
import com.projectbrain.organization.api.OrgTx;
import com.projectbrain.organization.api.Permission;
import com.projectbrain.portal.api.ScopeVersions;
import com.projectbrain.shared.web.ConflictException;
import com.projectbrain.shared.web.NotFoundException;
import com.projectbrain.shared.web.UnprocessableException;
import org.springframework.stereotype.Service;

/**
 * Contracts for a client's project: an approved scope version, terms and payment milestones. Owner and Admin draft;
 * only the Owner sends or withdraws. The client accepts or asks for changes in the portal.
 */
@Service
class ContractService {

	private final ContractStore store;

	private final ClientDirectory clients;

	private final ScopeVersions scopes;

	private final BillingParties parties;

	private final OrgTx orgTx;

	private final CurrentUserProvider currentUser;

	private final AuditLog auditLog;

	ContractService(ContractStore store, ClientDirectory clients, ScopeVersions scopes, BillingParties parties,
			OrgTx orgTx, CurrentUserProvider currentUser, AuditLog auditLog) {
		this.store = store;
		this.clients = clients;
		this.scopes = scopes;
		this.parties = parties;
		this.orgTx = orgTx;
		this.currentUser = currentUser;
		this.auditLog = auditLog;
	}

	List<ContractView> list(UUID orgId, UUID projectId, UUID clientId) {
		return orgTx.inOrg(orgId, Permission.MANAGE_COMMERCIAL,
				() -> store.list(orgId, projectId, clientId).stream().map(this::view).toList());
	}

	ContractView get(UUID orgId, UUID id) {
		return orgTx.inOrg(orgId, Permission.MANAGE_COMMERCIAL, () -> view(require(orgId, id)));
	}

	ContractView create(UUID orgId, UUID projectId, Fields fields) {
		UUID actor = currentUser.get().id();
		return orgTx.inOrg(orgId, Permission.MANAGE_COMMERCIAL, () -> {
			ClientRef client = linkedClient(orgId, projectId);
			Money.requireInRange(fields.total());
			requireApprovedScope(orgId, projectId, fields.scopeVersionId());
			UUID id = UUID.randomUUID();
			store.insert(orgId, id, client.id(), projectId, fields, actor);
			auditLog.record(orgId, "CONTRACT_CREATED", "CONTRACT", id, Map.of("projectId", projectId.toString()));
			return view(require(orgId, id));
		});
	}

	ContractView update(UUID orgId, UUID id, Fields fields, long version) {
		return orgTx.inOrg(orgId, Permission.MANAGE_COMMERCIAL, () -> {
			Contract c = lockDraft(orgId, id);
			if (c.version() != version) {
				throw new ConflictException("The contract was changed by someone else. Reload and try again.");
			}
			Money.requireInRange(fields.total());
			requireApprovedScope(orgId, c.projectId(), fields.scopeVersionId());
			store.update(orgId, id, c.clientId(), fields);
			auditLog.record(orgId, "CONTRACT_UPDATED", "CONTRACT", id, Map.of());
			return view(require(orgId, id));
		});
	}

	void delete(UUID orgId, UUID id) {
		orgTx.inOrg(orgId, Permission.MANAGE_COMMERCIAL, () -> {
			lockDraft(orgId, id);
			store.delete(orgId, id);
			auditLog.record(orgId, "CONTRACT_DELETED", "CONTRACT", id, Map.of());
			return null;
		});
	}

	SentContract send(UUID orgId, UUID id) {
		UUID actor = currentUser.get().id();
		return orgTx.inOrg(orgId, Permission.APPROVE_COMMERCIAL, () -> {
			Contract c = lockDraft(orgId, id);
			ClientRef client = linkedClient(orgId, c.projectId());
			if (!client.id().equals(c.clientId())) {
				throw new ConflictException("This project now belongs to another client. Start a new contract.");
			}
			requireApprovedScope(orgId, c.projectId(), c.scopeVersionId());
			if (c.ownershipTerms() == null || c.confidentialityTerms() == null || c.paymentTerms() == null) {
				throw new UnprocessableException("Fill in ownership, confidentiality and payment terms.");
			}
			if (store.milestones(id).isEmpty()) {
				throw new UnprocessableException("Add at least one payment milestone.");
			}
			if (store.hasSent(orgId, c.projectId())) {
				throw new ConflictException("This project already has a contract waiting for the client. Withdraw it first.");
			}
			int number = store.nextNumber(orgId, c.projectId());
			store.markSent(orgId, id, number, parties.seller(orgId), parties.buyer(orgId, c.clientId()), actor);
			auditLog.record(orgId, "CONTRACT_SENT", "CONTRACT", id, Map.of("number", number, "total",
					CommercialViews.money(c.total()), "currency", c.currency()));
			return new SentContract(view(require(orgId, id)), scopes.hasPortalAccess(orgId, c.clientId()));
		});
	}

	ContractView withdraw(UUID orgId, UUID id) {
		UUID actor = currentUser.get().id();
		return orgTx.inOrg(orgId, Permission.APPROVE_COMMERCIAL, () -> {
			Contract c = store.lock(orgId, id).orElseThrow(() -> new NotFoundException("Contract not found."));
			if (!"SENT".equals(c.status())) {
				throw new ConflictException("Only a sent contract can be withdrawn.");
			}
			store.markWithdrawn(orgId, id, actor);
			auditLog.record(orgId, "CONTRACT_WITHDRAWN", "CONTRACT", id, Map.of("number", c.number()));
			return view(require(orgId, id));
		});
	}

	ContractView view(Contract c) {
		return ContractView.of(c, store.milestones(c.id()));
	}

	private ClientRef linkedClient(UUID orgId, UUID projectId) {
		return clients.clientOfProject(orgId, projectId)
			.filter(ClientRef::active)
			.orElseThrow(() -> new ConflictException("Link this project to a client first."));
	}

	private void requireApprovedScope(UUID orgId, UUID projectId, UUID scopeVersionId) {
		scopes.find(orgId, scopeVersionId)
			.filter(s -> s.projectId().equals(projectId) && "APPROVED".equals(s.status()))
			.orElseThrow(() -> new UnprocessableException("Choose an approved scope version of this project."));
	}

	private Contract require(UUID orgId, UUID id) {
		return store.find(orgId, id).orElseThrow(() -> new NotFoundException("Contract not found."));
	}

	private Contract lockDraft(UUID orgId, UUID id) {
		Contract c = store.lock(orgId, id).orElseThrow(() -> new NotFoundException("Contract not found."));
		if (!"DRAFT".equals(c.status())) {
			throw new ConflictException(CommercialViews.ONLY_DRAFTS);
		}
		return c;
	}

	record SentContract(ContractView contract, boolean hasPortalAccess) {
	}

}
