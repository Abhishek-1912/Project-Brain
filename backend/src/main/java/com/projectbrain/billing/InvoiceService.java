package com.projectbrain.billing;

import java.math.BigDecimal;
import java.time.LocalDate;
import java.time.ZoneId;
import java.util.List;
import java.util.Map;
import java.util.UUID;

import com.projectbrain.audit.api.AuditLog;
import com.projectbrain.billing.InvoiceStore.Fields;
import com.projectbrain.billing.InvoiceStore.Invoice;
import com.projectbrain.billing.InvoiceStore.LineInput;
import com.projectbrain.billing.api.BillingParties;
import com.projectbrain.billing.api.DocumentNumbers;
import com.projectbrain.billing.api.DocumentNumbers.DocumentKind;
import com.projectbrain.commercial.api.CommercialContracts;
import com.projectbrain.commercial.api.CommercialContracts.MilestoneRef;
import com.projectbrain.crm.api.ClientDirectory;
import com.projectbrain.crm.api.ClientDirectory.ClientRef;
import com.projectbrain.identity.api.CurrentUserProvider;
import com.projectbrain.organization.api.OrgTx;
import com.projectbrain.organization.api.Permission;
import com.projectbrain.shared.web.ConflictException;
import com.projectbrain.shared.web.NotFoundException;
import com.projectbrain.shared.web.UnprocessableException;
import org.springframework.stereotype.Service;

/**
 * Invoices for a client's project, written by hand or made from an accepted contract's milestone. Sending numbers and
 * freezes them. Owner and Admin; only the Owner cancels.
 */
@Service
class InvoiceService {

	static final ZoneId INDIA = ZoneId.of("Asia/Kolkata");

	private final InvoiceStore store;

	private final ClientDirectory clients;

	private final CommercialContracts contracts;

	private final BillingParties parties;

	private final DocumentNumbers numbers;

	private final OrgTx orgTx;

	private final CurrentUserProvider currentUser;

	private final AuditLog auditLog;

	InvoiceService(InvoiceStore store, ClientDirectory clients, CommercialContracts contracts, BillingParties parties,
			DocumentNumbers numbers, OrgTx orgTx, CurrentUserProvider currentUser, AuditLog auditLog) {
		this.store = store;
		this.clients = clients;
		this.contracts = contracts;
		this.parties = parties;
		this.numbers = numbers;
		this.orgTx = orgTx;
		this.currentUser = currentUser;
		this.auditLog = auditLog;
	}

	static LocalDate today() {
		return LocalDate.now(INDIA);
	}

	List<InvoiceView> list(UUID orgId, UUID clientId, UUID projectId, String status, boolean overdue) {
		return orgTx.inOrg(orgId, Permission.MANAGE_COMMERCIAL, () -> store
			.list(clientId, projectId, status, overdue, today())
			.stream()
			.map(this::view)
			.toList());
	}

	InvoiceView get(UUID orgId, UUID id) {
		return orgTx.inOrg(orgId, Permission.MANAGE_COMMERCIAL, () -> view(require(id)));
	}

	InvoiceView create(UUID orgId, UUID projectId, Fields fields) {
		UUID actor = currentUser.get().id();
		requireTaxPair(fields);
		return orgTx.inOrg(orgId, Permission.MANAGE_COMMERCIAL, () -> {
			ClientRef client = linkedClient(orgId, projectId);
			BillingParties.Defaults defaults = parties.defaults(orgId);
			boolean noTax = fields.taxLabel() == null && fields.taxPercent() == null;
			Fields filled = fields.with(fields.dueDate() != null ? fields.dueDate()
					: today().plusDays(defaults.paymentTermsDays()), noTax ? defaults.taxLabel() : fields.taxLabel(),
					noTax ? defaults.taxPercent() : fields.taxPercent());
			UUID id = UUID.randomUUID();
			store.insert(orgId, id, client.id(), projectId, null, null, filled, actor);
			auditLog.record(orgId, "INVOICE_CREATED", "INVOICE", id, Map.of("projectId", projectId.toString()));
			return view(require(id));
		});
	}

	InvoiceView createFromMilestone(UUID orgId, UUID contractId, UUID milestoneId) {
		UUID actor = currentUser.get().id();
		return orgTx.inOrg(orgId, Permission.MANAGE_COMMERCIAL, () -> {
			MilestoneRef m = contracts.milestone(orgId, contractId, milestoneId)
				.orElseThrow(() -> new NotFoundException("Milestone not found."));
			if (!"ACCEPTED".equals(m.contractStatus())) {
				throw new ConflictException("The client has not accepted this contract yet.");
			}
			if (m.invoiceId() != null) {
				throw new ConflictException("This milestone already has an invoice.");
			}
			BillingParties.Defaults defaults = parties.defaults(orgId);
			Fields fields = new Fields(m.currency(), today().plusDays(defaults.paymentTermsDays()), null,
					defaults.taxLabel(), defaults.taxPercent(), List.of(new LineInput(m.title(), BigDecimal.ONE, m.amount())));
			UUID id = UUID.randomUUID();
			store.insert(orgId, id, m.clientId(), m.projectId(), contractId, milestoneId, fields, actor);
			contracts.setMilestoneInvoice(orgId, milestoneId, id);
			auditLog.record(orgId, "INVOICE_CREATED", "INVOICE", id, Map.of("contractId", contractId.toString()));
			return view(require(id));
		});
	}

	InvoiceView update(UUID orgId, UUID id, Fields fields, long version) {
		requireTaxPair(fields);
		return orgTx.inOrg(orgId, Permission.MANAGE_COMMERCIAL, () -> {
			Invoice i = lockDraft(orgId, id);
			if (i.version() != version) {
				throw new ConflictException("The invoice was changed by someone else. Reload and try again.");
			}
			store.update(orgId, id, i.clientId(), fields.dueDate() == null ? fields.with(i.dueDate(),
					fields.taxLabel(), fields.taxPercent()) : fields);
			auditLog.record(orgId, "INVOICE_UPDATED", "INVOICE", id, Map.of());
			return view(require(id));
		});
	}

	void delete(UUID orgId, UUID id) {
		orgTx.inOrg(orgId, Permission.MANAGE_COMMERCIAL, () -> {
			Invoice i = lockDraft(orgId, id);
			if (i.milestoneId() != null) {
				contracts.setMilestoneInvoice(orgId, i.milestoneId(), null);
			}
			store.delete(orgId, id);
			auditLog.record(orgId, "INVOICE_DELETED", "INVOICE", id, Map.of());
			return null;
		});
	}

	InvoiceView send(UUID orgId, UUID id) {
		UUID actor = currentUser.get().id();
		return orgTx.inOrg(orgId, Permission.MANAGE_COMMERCIAL, () -> {
			Invoice i = lockDraft(orgId, id);
			ClientRef client = linkedClient(orgId, i.projectId());
			if (!client.id().equals(i.clientId())) {
				throw new ConflictException("This project now belongs to another client. Start a new invoice.");
			}
			LocalDate issued = today();
			LocalDate due = i.dueDate() != null ? i.dueDate() : issued.plusDays(parties.defaults(orgId).paymentTermsDays());
			String number = numbers.next(orgId, DocumentKind.INVOICE, issued);
			store.markSent(orgId, id, number, issued, due, parties.seller(orgId), parties.buyer(orgId, i.clientId()),
					actor);
			auditLog.record(orgId, "INVOICE_SENT", "INVOICE", id,
					Map.of("number", number, "total", BillingText.money(i.total()), "currency", i.currency()));
			return view(require(id));
		});
	}

	InvoiceView cancel(UUID orgId, UUID id, String reason) {
		UUID actor = currentUser.get().id();
		String cleanReason = BillingText.clean(reason);
		if (cleanReason == null) {
			throw new UnprocessableException("Give a reason.");
		}
		return orgTx.inOrg(orgId, Permission.APPROVE_COMMERCIAL, () -> {
			Invoice i = store.lock(orgId, id).orElseThrow(() -> new NotFoundException("Invoice not found."));
			if ("DRAFT".equals(i.status()) || "CANCELLED".equals(i.status())) {
				throw new ConflictException("Only a sent invoice can be cancelled.");
			}
			if (store.hasLivePayment(id)) {
				throw new ConflictException("Void its payments before cancelling this invoice.");
			}
			store.markCancelled(orgId, id, cleanReason, actor);
			if (i.milestoneId() != null) {
				contracts.setMilestoneInvoice(orgId, i.milestoneId(), null);
			}
			auditLog.record(orgId, "INVOICE_CANCELLED", "INVOICE", id, Map.of("number", i.number()));
			return view(require(id));
		});
	}

	/** Must run inside an organization or portal transaction. */
	InvoiceView view(Invoice i) {
		return InvoiceView.of(i, store.lines(i.id()), store.payments(i.id()), today());
	}

	private ClientRef linkedClient(UUID orgId, UUID projectId) {
		return clients.clientOfProject(orgId, projectId)
			.filter(ClientRef::active)
			.orElseThrow(() -> new ConflictException("Link this project to a client first."));
	}

	private Invoice require(UUID id) {
		return store.find(id).orElseThrow(() -> new NotFoundException("Invoice not found."));
	}

	private Invoice lockDraft(UUID orgId, UUID id) {
		Invoice i = store.lock(orgId, id).orElseThrow(() -> new NotFoundException("Invoice not found."));
		if (!"DRAFT".equals(i.status())) {
			throw new ConflictException("Only drafts can be changed.");
		}
		return i;
	}

	private static void requireTaxPair(Fields fields) {
		if ((fields.taxLabel() == null) != (fields.taxPercent() == null)) {
			throw new UnprocessableException("Give both a tax label and a tax percent, or neither.");
		}
	}

}
