package com.projectbrain.billing;

import java.math.BigDecimal;
import java.time.LocalDate;
import java.util.Map;
import java.util.Optional;
import java.util.UUID;

import com.projectbrain.audit.api.AuditLog;
import com.projectbrain.billing.InvoiceStore.Invoice;
import com.projectbrain.identity.api.CurrentUserProvider;
import com.projectbrain.organization.api.OrgTx;
import com.projectbrain.organization.api.Permission;
import com.projectbrain.shared.web.ConflictException;
import com.projectbrain.shared.web.NotFoundException;
import com.projectbrain.shared.web.UnprocessableException;
import org.springframework.jdbc.core.simple.JdbcClient;
import org.springframework.stereotype.Service;

/**
 * Payments received by bank transfer, UPI, cash or cheque, recorded by Owner or Admin. A wrong one is voided by the
 * Owner with a reason. The invoice's amount paid and status change in the same transaction.
 */
@Service
class PaymentService {

	private final InvoiceStore invoices;

	private final InvoiceService invoiceService;

	private final JdbcClient jdbc;

	private final OrgTx orgTx;

	private final CurrentUserProvider currentUser;

	private final AuditLog auditLog;

	PaymentService(InvoiceStore invoices, InvoiceService invoiceService, JdbcClient jdbc, OrgTx orgTx,
			CurrentUserProvider currentUser, AuditLog auditLog) {
		this.invoices = invoices;
		this.invoiceService = invoiceService;
		this.jdbc = jdbc;
		this.orgTx = orgTx;
		this.currentUser = currentUser;
		this.auditLog = auditLog;
	}

	/** The status that follows from the amount paid. */
	static String statusFor(BigDecimal paid, BigDecimal total) {
		if (paid.signum() == 0) {
			return "SENT";
		}
		return paid.compareTo(total) < 0 ? "PARTLY_PAID" : "PAID";
	}

	InvoiceView record(UUID orgId, UUID invoiceId, ManualPayment p) {
		UUID actor = currentUser.get().id();
		return orgTx.inOrg(orgId, Permission.MANAGE_COMMERCIAL, () -> {
			Invoice i = invoices.lock(orgId, invoiceId).orElseThrow(() -> new NotFoundException("Invoice not found."));
			if (!"SENT".equals(i.status()) && !"PARTLY_PAID".equals(i.status())) {
				throw new ConflictException("This invoice is not open for payment.");
			}
			if (p.amount().compareTo(InvoiceView.amountDue(i)) > 0) {
				throw new UnprocessableException("This is more than the amount due.");
			}
			UUID id = UUID.randomUUID();
			jdbc.sql("""
					INSERT INTO brain.payments (id, organization_id, client_id, invoice_id, amount, method, received_on,
					    reference, note, recorded_by)
					VALUES (:id, :orgId, :clientId, :invoiceId, :amount, :method, :receivedOn, :reference, :note, :by)
					""")
				.param("id", id)
				.param("orgId", orgId)
				.param("clientId", i.clientId())
				.param("invoiceId", invoiceId)
				.param("amount", p.amount())
				.param("method", p.method())
				.param("receivedOn", p.receivedOn())
				.param("reference", p.reference())
				.param("note", p.note())
				.param("by", actor)
				.update();
			BigDecimal paid = i.amountPaid().add(p.amount());
			invoices.setPaid(orgId, invoiceId, paid, statusFor(paid, i.total()));
			auditLog.record(orgId, "PAYMENT_RECORDED", "INVOICE", invoiceId,
					Map.of("amount", BillingText.money(p.amount()), "currency", i.currency(), "method", p.method()));
			return invoiceService.view(invoices.find(invoiceId).orElseThrow());
		});
	}

	InvoiceView voidPayment(UUID orgId, UUID paymentId, String reason) {
		UUID actor = currentUser.get().id();
		String cleanReason = BillingText.clean(reason);
		if (cleanReason == null) {
			throw new UnprocessableException("Give a reason.");
		}
		return orgTx.inOrg(orgId, Permission.APPROVE_COMMERCIAL, () -> {
			PaymentRow first = find(orgId, paymentId).orElseThrow(() -> new NotFoundException("Payment not found."));
			Invoice i = invoices.lock(orgId, first.invoiceId()).orElseThrow();
			// Read again after the invoice lock, so a void that finished while this one waited is seen.
			PaymentRow p = find(orgId, paymentId).orElseThrow(() -> new NotFoundException("Payment not found."));
			if ("GATEWAY".equals(p.method())) {
				throw new ConflictException("Online payments cannot be voided.");
			}
			if (p.voided()) {
				throw new ConflictException("This payment was already voided.");
			}
			if ("CANCELLED".equals(i.status())) {
				throw new ConflictException("This invoice is cancelled.");
			}
			jdbc.sql("""
					UPDATE brain.payments SET voided_at = now(), voided_by = :by, void_reason = :reason
					WHERE organization_id = :orgId AND id = :id AND voided_at IS NULL
					""").param("orgId", orgId).param("id", paymentId).param("by", actor).param("reason", cleanReason).update();
			BigDecimal paid = i.amountPaid().subtract(p.amount()).max(BigDecimal.ZERO);
			invoices.setPaid(orgId, i.id(), paid, statusFor(paid, i.total()));
			auditLog.record(orgId, "PAYMENT_VOIDED", "INVOICE", i.id(),
					Map.of("amount", BillingText.money(p.amount()), "currency", i.currency()));
			return invoiceService.view(invoices.find(i.id()).orElseThrow());
		});
	}

	private Optional<PaymentRow> find(UUID orgId, UUID id) {
		return jdbc.sql("SELECT invoice_id, amount, method, voided_at IS NOT NULL AS voided FROM brain.payments "
				+ "WHERE organization_id = :orgId AND id = :id")
			.param("orgId", orgId)
			.param("id", id)
			.query((row, n) -> new PaymentRow(row.getObject("invoice_id", UUID.class), row.getBigDecimal("amount"),
					row.getString("method"), row.getBoolean("voided")))
			.optional();
	}

	record ManualPayment(BigDecimal amount, String method, LocalDate receivedOn, String reference, String note) {
	}

	private record PaymentRow(UUID invoiceId, BigDecimal amount, String method, boolean voided) {
	}

}
