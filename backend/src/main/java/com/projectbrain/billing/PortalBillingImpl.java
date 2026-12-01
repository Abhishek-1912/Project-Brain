package com.projectbrain.billing;

import java.util.List;
import java.util.Optional;
import java.util.UUID;

import com.projectbrain.billing.InvoiceStore.Invoice;
import com.projectbrain.billing.api.PortalBilling;
import org.springframework.stereotype.Component;

@Component
class PortalBillingImpl implements PortalBilling {

	private final InvoiceStore store;

	private final GatewayPaymentService gateway;

	PortalBillingImpl(InvoiceStore store, GatewayPaymentService gateway) {
		this.store = store;
		this.gateway = gateway;
	}

	@Override
	public CreatedPaymentOrder createPaymentOrder(UUID invoiceId) {
		return gateway.createOrder(invoiceId);
	}

	@Override
	public void confirmPayment(String gatewayOrderId, String gatewayPaymentId, String signature) {
		gateway.confirm(gatewayOrderId, gatewayPaymentId, signature);
	}

	@Override
	public List<PortalInvoice> invoices(UUID projectIdOrNull) {
		return store.list(null, projectIdOrNull, null, false, InvoiceService.today()).stream().map(this::view).toList();
	}

	@Override
	public Optional<PortalInvoice> invoice(UUID invoiceId) {
		return store.find(invoiceId).map(this::view);
	}

	/** Leaves out what is internal: who recorded payments, payment notes, cancel reasons and overpayment. */
	private PortalInvoice view(Invoice i) {
		InvoiceView v = InvoiceView.of(i, store.lines(i.id()), store.payments(i.id()), InvoiceService.today());
		return new PortalInvoice(v.id(), v.projectId(), v.number(), v.currency(), v.issueDate(), v.dueDate(), v.notes(),
				v.taxLabel(), v.taxPercent(), v.subtotal(), v.taxAmount(), v.total(), v.amountPaid(), v.amountDue(),
				v.overdue(), v.seller(), v.buyer(), v.status(),
				v.lines()
					.stream()
					.map(l -> new PortalLine(l.position(), l.description(), l.quantity(), l.unitPrice(), l.amount()))
					.toList(),
				v.payments()
					.stream()
					.filter(p -> !p.voided())
					.map(p -> new PortalPayment(p.amount(), p.method(), p.receivedOn(), p.reference()))
					.toList());
	}

}
