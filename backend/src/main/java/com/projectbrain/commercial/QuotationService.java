package com.projectbrain.commercial;

import java.util.List;
import java.util.Map;
import java.util.UUID;

import com.projectbrain.audit.api.AuditLog;
import com.projectbrain.billing.api.BillingParties;
import com.projectbrain.billing.api.DocumentNumbers;
import com.projectbrain.billing.api.DocumentNumbers.DocumentKind;
import com.projectbrain.commercial.QuotationStore.Fields;
import com.projectbrain.commercial.QuotationStore.Quotation;
import com.projectbrain.crm.api.ClientDirectory;
import com.projectbrain.identity.api.CurrentUserProvider;
import com.projectbrain.organization.api.OrgTx;
import com.projectbrain.organization.api.Permission;
import com.projectbrain.shared.web.ConflictException;
import com.projectbrain.shared.web.NotFoundException;
import com.projectbrain.shared.web.UnprocessableException;
import org.springframework.stereotype.Service;

/** Priced lines for an opportunity. Drafts are edited; sending numbers and freezes them. Owner and Admin. */
@Service
class QuotationService {

	private final QuotationStore store;

	private final ClientDirectory directory;

	private final BillingParties billing;

	private final DocumentNumbers numbers;

	private final OrgTx orgTx;

	private final CurrentUserProvider currentUser;

	private final AuditLog auditLog;

	QuotationService(QuotationStore store, ClientDirectory directory, BillingParties billing, DocumentNumbers numbers,
			OrgTx orgTx, CurrentUserProvider currentUser, AuditLog auditLog) {
		this.store = store;
		this.directory = directory;
		this.billing = billing;
		this.numbers = numbers;
		this.orgTx = orgTx;
		this.currentUser = currentUser;
		this.auditLog = auditLog;
	}

	List<QuotationView> list(UUID orgId, UUID opportunityId) {
		return orgTx.inOrg(orgId, Permission.MANAGE_COMMERCIAL,
				() -> store.list(orgId, opportunityId).stream().map(q -> view(orgId, q)).toList());
	}

	QuotationView get(UUID orgId, UUID id) {
		return orgTx.inOrg(orgId, Permission.MANAGE_COMMERCIAL, () -> view(orgId, require(orgId, id)));
	}

	QuotationView create(UUID orgId, UUID opportunityId, Fields fields) {
		UUID actor = currentUser.get().id();
		requireTaxPair(fields);
		return orgTx.inOrg(orgId, Permission.MANAGE_COMMERCIAL, () -> {
			directory.opportunity(orgId, opportunityId)
				.orElseThrow(() -> new NotFoundException("Opportunity not found."));
			Fields withTax = fields;
			if (fields.taxLabel() == null && fields.taxPercent() == null) {
				BillingParties.Defaults defaults = billing.defaults(orgId);
				withTax = fields.withTax(defaults.taxLabel(), defaults.taxPercent());
			}
			UUID id = UUID.randomUUID();
			store.insert(orgId, id, opportunityId, withTax, null, actor);
			auditLog.record(orgId, "QUOTATION_CREATED", "QUOTATION", id, Map.of());
			return view(orgId, require(orgId, id));
		});
	}

	QuotationView update(UUID orgId, UUID id, Fields fields, long version) {
		requireTaxPair(fields);
		return orgTx.inOrg(orgId, Permission.MANAGE_COMMERCIAL, () -> {
			Quotation q = lockDraft(orgId, id);
			if (q.version() != version) {
				throw new ConflictException("The quotation was changed by someone else. Reload and try again.");
			}
			store.update(orgId, id, fields);
			auditLog.record(orgId, "QUOTATION_UPDATED", "QUOTATION", id, Map.of());
			return view(orgId, require(orgId, id));
		});
	}

	void delete(UUID orgId, UUID id) {
		orgTx.inOrg(orgId, Permission.MANAGE_COMMERCIAL, () -> {
			lockDraft(orgId, id);
			if (store.usedByProposal(orgId, id, false)) {
				throw new ConflictException("This quotation is used by a proposal.");
			}
			store.delete(orgId, id);
			auditLog.record(orgId, "QUOTATION_DELETED", "QUOTATION", id, Map.of());
			return null;
		});
	}

	QuotationView send(UUID orgId, UUID id) {
		UUID actor = currentUser.get().id();
		return orgTx.inOrg(orgId, Permission.MANAGE_COMMERCIAL, () -> {
			sendInTx(orgId, lockDraft(orgId, id), actor);
			return view(orgId, require(orgId, id));
		});
	}

	/** Must run inside an organization transaction, on a locked draft. */
	void sendInTx(UUID orgId, Quotation draft, UUID actor) {
		String number = numbers.next(orgId, DocumentKind.QUOTATION, CommercialViews.today());
		store.markSent(orgId, draft.id(), number, actor);
		auditLog.record(orgId, "QUOTATION_SENT", "QUOTATION", draft.id(),
				Map.of("number", number, "total", CommercialViews.money(draft.total()), "currency", draft.currency()));
	}

	QuotationView revise(UUID orgId, UUID id) {
		UUID actor = currentUser.get().id();
		return orgTx.inOrg(orgId, Permission.MANAGE_COMMERCIAL, () -> {
			Quotation q = store.lock(orgId, id).orElseThrow(() -> new NotFoundException("Quotation not found."));
			if (!"SENT".equals(q.status())) {
				throw new ConflictException("Only a sent quotation can be revised.");
			}
			UUID copy = UUID.randomUUID();
			List<QuotationStore.LineInput> lines = store.lines(orgId, id)
				.stream()
				.map(l -> new QuotationStore.LineInput(l.description(), l.quantity(), l.unitPrice()))
				.toList();
			store.insert(orgId, copy, q.opportunityId(), new Fields(q.title(), q.currency(), q.validUntil(), q.notes(),
					q.taxLabel(), q.taxPercent(), lines), id, actor);
			store.setStatus(orgId, id, "SUPERSEDED", null);
			auditLog.record(orgId, "QUOTATION_REVISED", "QUOTATION", copy, Map.of("revisedFromId", id.toString()));
			return view(orgId, require(orgId, copy));
		});
	}

	QuotationView recordOutcome(UUID orgId, UUID id, String outcome) {
		UUID actor = currentUser.get().id();
		return orgTx.inOrg(orgId, Permission.MANAGE_COMMERCIAL, () -> {
			Quotation q = store.lock(orgId, id).orElseThrow(() -> new NotFoundException("Quotation not found."));
			if (!"SENT".equals(q.status())) {
				throw new ConflictException("Only a sent quotation can have an outcome.");
			}
			if (store.usedByProposal(orgId, id, true)) {
				throw new ConflictException("Record the outcome on the proposal that uses this quotation.");
			}
			setOutcomeInTx(orgId, q, outcome, actor);
			return view(orgId, require(orgId, id));
		});
	}

	/** Must run inside an organization transaction. Only changes a sent quotation. */
	void setOutcomeInTx(UUID orgId, Quotation q, String outcome, UUID actor) {
		if (!"SENT".equals(q.status())) {
			return;
		}
		store.setStatus(orgId, q.id(), outcome, actor);
		auditLog.record(orgId, "QUOTATION_OUTCOME_RECORDED", "QUOTATION", q.id(), Map.of("status", outcome));
	}

	/** Must run inside an organization transaction. */
	QuotationView view(UUID orgId, Quotation q) {
		return QuotationView.of(q, store.lines(orgId, q.id()), CommercialViews.today());
	}

	private Quotation require(UUID orgId, UUID id) {
		return store.find(orgId, id).orElseThrow(() -> new NotFoundException("Quotation not found."));
	}

	private Quotation lockDraft(UUID orgId, UUID id) {
		Quotation q = store.lock(orgId, id).orElseThrow(() -> new NotFoundException("Quotation not found."));
		if (!"DRAFT".equals(q.status())) {
			throw new ConflictException(CommercialViews.ONLY_DRAFTS);
		}
		return q;
	}

	private static void requireTaxPair(Fields fields) {
		if ((fields.taxLabel() == null) != (fields.taxPercent() == null)) {
			throw new UnprocessableException("Give both a tax label and a tax percent, or neither.");
		}
	}

}
