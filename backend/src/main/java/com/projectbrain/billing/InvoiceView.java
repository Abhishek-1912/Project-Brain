package com.projectbrain.billing;

import java.math.BigDecimal;
import java.time.LocalDate;
import java.time.OffsetDateTime;
import java.util.List;
import java.util.UUID;

import com.projectbrain.billing.InvoiceStore.Invoice;
import com.projectbrain.billing.InvoiceStore.Line;
import com.projectbrain.billing.InvoiceStore.Payment;
import com.projectbrain.billing.api.BillingParties.Party;

/** An invoice as the team sees it. Amount due, overdue and overpaid are worked out when read. */
record InvoiceView(UUID id, UUID clientId, UUID projectId, UUID contractId, UUID milestoneId, String number,
		String currency, LocalDate issueDate, LocalDate dueDate, String notes, String taxLabel, String taxPercent,
		String subtotal, String taxAmount, String total, String amountPaid, String amountDue, boolean overdue,
		boolean overpaid, Party seller, Party buyer, String status, OffsetDateTime sentAt, OffsetDateTime cancelledAt,
		String cancelReason, List<LineView> lines, List<PaymentView> payments, long version) {

	static InvoiceView of(Invoice i, List<Line> lines, List<Payment> payments, LocalDate today) {
		return new InvoiceView(i.id(), i.clientId(), i.projectId(), i.contractId(), i.milestoneId(), i.number(),
				i.currency(), i.issueDate(), i.dueDate(), i.notes(), i.taxLabel(), BillingText.money(i.taxPercent()),
				BillingText.money(i.subtotal()), BillingText.money(i.taxAmount()), BillingText.money(i.total()),
				BillingText.money(i.amountPaid()), BillingText.money(amountDue(i)), overdue(i, today),
				overpaid(i), i.seller(), i.buyer(), i.status(), i.sentAt(), i.cancelledAt(),
				i.cancelReason(), lines.stream().map(LineView::of).toList(),
				payments.stream().map(PaymentView::of).toList(), i.version());
	}

	/** A cancelled invoice owes nothing. */
	static BigDecimal amountDue(Invoice i) {
		if ("CANCELLED".equals(i.status())) {
			return BigDecimal.ZERO;
		}
		return i.total().subtract(i.amountPaid()).max(BigDecimal.ZERO);
	}

	/** More was paid than the total, or anything was paid on a cancelled invoice (it arrived after the cancel). */
	static boolean overpaid(Invoice i) {
		return "CANCELLED".equals(i.status()) ? i.amountPaid().signum() > 0 : i.amountPaid().compareTo(i.total()) > 0;
	}

	static boolean overdue(Invoice i, LocalDate today) {
		return ("SENT".equals(i.status()) || "PARTLY_PAID".equals(i.status())) && i.dueDate() != null
				&& i.dueDate().isBefore(today);
	}

	record LineView(int position, String description, String quantity, String unitPrice, String amount) {

		static LineView of(Line l) {
			return new LineView(l.position(), l.description(), BillingText.money(l.quantity()),
					BillingText.money(l.unitPrice()), BillingText.money(l.amount()));
		}

	}

	record PaymentView(UUID id, String amount, String method, LocalDate receivedOn, String reference, String note,
			String gateway, boolean voided, String voidReason, OffsetDateTime createdAt) {

		static PaymentView of(Payment p) {
			return new PaymentView(p.id(), BillingText.money(p.amount()), p.method(), p.receivedOn(), p.reference(),
					p.note(), p.gateway(), p.voidedAt() != null, p.voidReason(), p.createdAt());
		}

	}

}
