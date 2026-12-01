package com.projectbrain.billing.api;

import java.time.LocalDate;
import java.util.List;
import java.util.Optional;
import java.util.UUID;

import com.projectbrain.billing.api.BillingParties.Party;

/**
 * Invoices as a client contact sees them. Must run inside a portal transaction: reads rely on the portal policies,
 * which show only sent invoices of the current client's linked projects and payments that are not voided.
 */
public interface PortalBilling {

	List<PortalInvoice> invoices(UUID projectIdOrNull);

	Optional<PortalInvoice> invoice(UUID invoiceId);

	/** Must run inside a portal transaction. Throws 503 PAYMENTS_NOT_CONFIGURED while no gateway is set up. */
	CreatedPaymentOrder createPaymentOrder(UUID invoiceId);

	/** Runs in its own transaction, not a portal one. Checks the checkout signature, then records the payment once. */
	void confirmPayment(String gatewayOrderId, String gatewayPaymentId, String signature);

	record PortalInvoice(UUID id, UUID projectId, String number, String currency, LocalDate issueDate,
			LocalDate dueDate, String notes, String taxLabel, String taxPercent, String subtotal, String taxAmount,
			String total, String amountPaid, String amountDue, boolean overdue, Party seller, Party buyer, String status,
			List<PortalLine> lines, List<PortalPayment> payments) {
	}

	record CreatedPaymentOrder(UUID orderId, String gatewayOrderId, String publicKeyId, String amount,
			String currency) {
	}

	record PortalLine(int position, String description, String quantity, String unitPrice, String amount) {
	}

	record PortalPayment(String amount, String method, LocalDate receivedOn, String reference) {
	}

}
