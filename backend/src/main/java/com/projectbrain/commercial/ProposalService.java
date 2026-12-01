package com.projectbrain.commercial;

import java.time.OffsetDateTime;
import java.util.List;
import java.util.Map;
import java.util.UUID;

import com.projectbrain.audit.api.AuditLog;
import com.projectbrain.commercial.ProposalStore.Fields;
import com.projectbrain.commercial.ProposalStore.Phase;
import com.projectbrain.commercial.ProposalStore.Proposal;
import com.projectbrain.commercial.QuotationStore.Quotation;
import com.projectbrain.crm.api.ClientDirectory;
import com.projectbrain.identity.api.CurrentUserProvider;
import com.projectbrain.organization.api.OrgTx;
import com.projectbrain.organization.api.Permission;
import com.projectbrain.shared.web.ConflictException;
import com.projectbrain.shared.web.NotFoundException;
import com.projectbrain.shared.web.UnprocessableException;
import org.springframework.stereotype.Service;

/**
 * Proposals for an opportunity: scope, deliverables, timeline, approach and a quotation for pricing. The team records
 * the outcome, which also goes to the quotation. Owner and Admin.
 */
@Service
class ProposalService {

	private final ProposalStore store;

	private final QuotationStore quotationStore;

	private final QuotationService quotations;

	private final ClientDirectory directory;

	private final OrgTx orgTx;

	private final CurrentUserProvider currentUser;

	private final AuditLog auditLog;

	ProposalService(ProposalStore store, QuotationStore quotationStore, QuotationService quotations,
			ClientDirectory directory, OrgTx orgTx, CurrentUserProvider currentUser, AuditLog auditLog) {
		this.store = store;
		this.quotationStore = quotationStore;
		this.quotations = quotations;
		this.directory = directory;
		this.orgTx = orgTx;
		this.currentUser = currentUser;
		this.auditLog = auditLog;
	}

	List<ProposalView> list(UUID orgId, UUID opportunityId) {
		return orgTx.inOrg(orgId, Permission.MANAGE_COMMERCIAL,
				() -> store.list(orgId, opportunityId).stream().map(p -> view(orgId, p)).toList());
	}

	ProposalView get(UUID orgId, UUID id) {
		return orgTx.inOrg(orgId, Permission.MANAGE_COMMERCIAL, () -> view(orgId, require(orgId, id)));
	}

	ProposalView create(UUID orgId, UUID opportunityId, Fields fields) {
		UUID actor = currentUser.get().id();
		return orgTx.inOrg(orgId, Permission.MANAGE_COMMERCIAL, () -> {
			directory.opportunity(orgId, opportunityId)
				.orElseThrow(() -> new NotFoundException("Opportunity not found."));
			requireQuotation(orgId, opportunityId, fields.quotationId());
			UUID id = UUID.randomUUID();
			store.insert(orgId, id, opportunityId, fields, null, actor);
			auditLog.record(orgId, "PROPOSAL_CREATED", "PROPOSAL", id, Map.of());
			return view(orgId, require(orgId, id));
		});
	}

	ProposalView update(UUID orgId, UUID id, Fields fields, long version) {
		return orgTx.inOrg(orgId, Permission.MANAGE_COMMERCIAL, () -> {
			Proposal p = lockDraft(orgId, id);
			if (p.version() != version) {
				throw new ConflictException("The proposal was changed by someone else. Reload and try again.");
			}
			requireQuotation(orgId, p.opportunityId(), fields.quotationId());
			store.update(orgId, id, fields);
			auditLog.record(orgId, "PROPOSAL_UPDATED", "PROPOSAL", id, Map.of());
			return view(orgId, require(orgId, id));
		});
	}

	void delete(UUID orgId, UUID id) {
		orgTx.inOrg(orgId, Permission.MANAGE_COMMERCIAL, () -> {
			lockDraft(orgId, id);
			store.delete(orgId, id);
			auditLog.record(orgId, "PROPOSAL_DELETED", "PROPOSAL", id, Map.of());
			return null;
		});
	}

	ProposalView send(UUID orgId, UUID id) {
		UUID actor = currentUser.get().id();
		return orgTx.inOrg(orgId, Permission.MANAGE_COMMERCIAL, () -> {
			Proposal p = lockDraft(orgId, id);
			if (p.quotationId() == null) {
				throw new UnprocessableException("Add pricing before sending this proposal.");
			}
			if (store.hasSent(orgId, p.opportunityId())) {
				throw new ConflictException("This opportunity already has a sent proposal. Withdraw it first.");
			}
			Quotation q = requireQuotation(orgId, p.opportunityId(), p.quotationId());
			if ("DRAFT".equals(q.status())) {
				quotations.sendInTx(orgId, quotationStore.lock(orgId, q.id()).orElseThrow(), actor);
			}
			store.setStatus(orgId, id, "SENT", actor);
			auditLog.record(orgId, "PROPOSAL_SENT", "PROPOSAL", id, Map.of());
			return view(orgId, require(orgId, id));
		});
	}

	ProposalView revise(UUID orgId, UUID id) {
		UUID actor = currentUser.get().id();
		return orgTx.inOrg(orgId, Permission.MANAGE_COMMERCIAL, () -> {
			Proposal p = store.lock(orgId, id).orElseThrow(() -> new NotFoundException("Proposal not found."));
			if (!"SENT".equals(p.status())) {
				throw new ConflictException("Only a sent proposal can be revised.");
			}
			store.setStatus(orgId, id, "SUPERSEDED", null);
			UUID copy = UUID.randomUUID();
			store.insert(orgId, copy, p.opportunityId(), p.fields(), id, actor);
			auditLog.record(orgId, "PROPOSAL_REVISED", "PROPOSAL", copy, Map.of("revisedFromId", id.toString()));
			return view(orgId, require(orgId, copy));
		});
	}

	ProposalView withdraw(UUID orgId, UUID id) {
		return orgTx.inOrg(orgId, Permission.MANAGE_COMMERCIAL, () -> {
			Proposal p = store.lock(orgId, id).orElseThrow(() -> new NotFoundException("Proposal not found."));
			if (!"SENT".equals(p.status())) {
				throw new ConflictException("Only a sent proposal can be withdrawn.");
			}
			store.setStatus(orgId, id, "WITHDRAWN", null);
			auditLog.record(orgId, "PROPOSAL_WITHDRAWN", "PROPOSAL", id, Map.of());
			return view(orgId, require(orgId, id));
		});
	}

	ProposalView recordOutcome(UUID orgId, UUID id, String outcome) {
		UUID actor = currentUser.get().id();
		return orgTx.inOrg(orgId, Permission.MANAGE_COMMERCIAL, () -> {
			Proposal p = store.lock(orgId, id).orElseThrow(() -> new NotFoundException("Proposal not found."));
			if (!"SENT".equals(p.status())) {
				throw new ConflictException("Only a sent proposal can have an outcome.");
			}
			store.setStatus(orgId, id, outcome, actor);
			quotations.setOutcomeInTx(orgId, quotationStore.lock(orgId, p.quotationId()).orElseThrow(), outcome, actor);
			auditLog.record(orgId, "PROPOSAL_OUTCOME_RECORDED", "PROPOSAL", id, Map.of("status", outcome));
			return view(orgId, require(orgId, id));
		});
	}

	private ProposalView view(UUID orgId, Proposal p) {
		QuotationView quotation = p.quotationId() == null ? null
				: quotations.view(orgId, quotationStore.find(orgId, p.quotationId()).orElseThrow());
		return new ProposalView(p.id(), p.opportunityId(), p.quotationId(), p.title(), p.scopeSummary(),
				p.deliverables(), p.timeline(), p.technicalApproach(), p.status(), p.revisedFromId(), p.sentAt(),
				p.outcomeAt(), quotation, p.version());
	}

	private Quotation requireQuotation(UUID orgId, UUID opportunityId, UUID quotationId) {
		if (quotationId == null) {
			return null;
		}
		Quotation q = quotationStore.find(orgId, quotationId)
			.filter(found -> found.opportunityId().equals(opportunityId))
			.orElseThrow(() -> new UnprocessableException("Choose a quotation from this opportunity."));
		if (!"DRAFT".equals(q.status()) && !"SENT".equals(q.status())) {
			throw new UnprocessableException("Choose a quotation that is a draft or sent.");
		}
		return q;
	}

	private Proposal require(UUID orgId, UUID id) {
		return store.find(orgId, id).orElseThrow(() -> new NotFoundException("Proposal not found."));
	}

	private Proposal lockDraft(UUID orgId, UUID id) {
		Proposal p = store.lock(orgId, id).orElseThrow(() -> new NotFoundException("Proposal not found."));
		if (!"DRAFT".equals(p.status())) {
			throw new ConflictException(CommercialViews.ONLY_DRAFTS);
		}
		return p;
	}

	record ProposalView(UUID id, UUID opportunityId, UUID quotationId, String title, String scopeSummary,
			List<String> deliverables, List<Phase> timeline, String technicalApproach, String status,
			UUID revisedFromId, OffsetDateTime sentAt, OffsetDateTime outcomeAt, QuotationView quotation, long version) {
	}

}
