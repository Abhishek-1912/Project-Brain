package com.projectbrain.billing;

import java.math.BigDecimal;
import java.util.Map;
import java.util.Optional;
import java.util.UUID;

import com.projectbrain.billing.InvoiceStore.Invoice;
import com.projectbrain.billing.PaymentGateway.CreatedOrder;
import com.projectbrain.billing.PaymentGateway.WebhookPayment;
import com.projectbrain.billing.api.PortalBilling.CreatedPaymentOrder;
import com.projectbrain.shared.web.NotFoundException;
import com.projectbrain.shared.web.ServiceUnavailableException;
import com.projectbrain.shared.web.UnprocessableException;
import com.projectbrain.plans.api.OrganizationAccess;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.jdbc.core.simple.JdbcClient;
import org.springframework.stereotype.Service;

/**
 * Online payment through the active gateway: payment orders from the portal, the checkout confirm step and the
 * gateway's webhook. Nothing here logs request bodies, headers or signatures.
 */
@Service
class GatewayPaymentService {

	static final String NOT_CONFIGURED = "PAYMENTS_NOT_CONFIGURED";

	private static final Logger log = LoggerFactory.getLogger(GatewayPaymentService.class);

	private final ActivePaymentGateway active;

	private final InvoiceStore invoices;

	private final GatewayTx gatewayTx;

	private final JdbcClient jdbc;

	private final OrganizationAccess orgAccess;

	GatewayPaymentService(ActivePaymentGateway active, InvoiceStore invoices, GatewayTx gatewayTx, JdbcClient jdbc,
			OrganizationAccess orgAccess) {
		this.active = active;
		this.invoices = invoices;
		this.gatewayTx = gatewayTx;
		this.jdbc = jdbc;
		this.orgAccess = orgAccess;
	}

	PaymentGateway gateway() {
		return active.get();
	}

	/** Must run inside a portal transaction. Creates an order for the amount still due. */
	CreatedPaymentOrder createOrder(UUID invoiceId) {
		orgAccess.requirePortalWritable();
		PaymentGateway gateway = requireConfigured();
		Invoice invoice = invoices.find(invoiceId).orElseThrow(() -> new NotFoundException("Not found."));
		if (!"SENT".equals(invoice.status()) && !"PARTLY_PAID".equals(invoice.status())) {
			throw new NotFoundException("Not found.");
		}
		BigDecimal due = InvoiceView.amountDue(invoice);
		CreatedOrder created = gateway.createOrder(invoiceId, due, invoice.currency());
		UUID orderId = jdbc.sql("SELECT brain.portal_create_payment_order(:invoice, :gateway, :orderId, :amount)")
			.param("invoice", invoiceId)
			.param("gateway", gateway.name())
			.param("orderId", created.gatewayOrderId())
			.param("amount", due)
			.query(UUID.class)
			.optional()
			.orElseThrow(() -> new NotFoundException("Not found."));
		return new CreatedPaymentOrder(orderId, created.gatewayOrderId(), created.publicKeyId(), BillingText.money(due),
				invoice.currency());
	}

	/** Runs in its own gateway transaction. A repeat of the same payment changes nothing. */
	void confirm(String gatewayOrderId, String gatewayPaymentId, String signature) {
		PaymentGateway gateway = requireConfigured();
		if (!gateway.verifyCheckout(gatewayOrderId, gatewayPaymentId, signature)) {
			throw new UnprocessableException("The payment could not be verified.");
		}
		String result = record(gateway, gatewayOrderId, gatewayPaymentId, null);
		switch (result) {
			case "OK", "DUPLICATE" -> {
			}
			case "AMOUNT_MISMATCH" -> throw new UnprocessableException("The payment could not be verified.");
			default -> throw new NotFoundException("Not found.");
		}
	}

	/** Returns 404, 400 or 200 for the webhook caller. Only the result code is logged. */
	int webhook(String gatewayName, byte[] body, Map<String, String> headers) {
		PaymentGateway gateway = active.get();
		if (!gateway.configured() || !gateway.name().equals(gatewayName)) {
			return 404;
		}
		Optional<WebhookPayment> payment = gateway.parseWebhook(body, headers);
		if (payment.isEmpty()) {
			log.info("Payment webhook ignored: not a verified captured payment");
			return 400;
		}
		WebhookPayment p = payment.get();
		String result = record(gateway, p.gatewayOrderId(), p.gatewayPaymentId(), p.amount());
		log.info("Payment webhook result: {}", result);
		return 200;
	}

	private String record(PaymentGateway gateway, String gatewayOrderId, String gatewayPaymentId, BigDecimal amount) {
		return gatewayTx.withOrder(gatewayOrderId, () -> jdbc
			.sql("SELECT brain.record_gateway_payment(:gateway, :paymentId, CAST(:amount AS numeric))")
			.param("gateway", gateway.name())
			.param("paymentId", gatewayPaymentId)
			.param("amount", amount)
			.query(String.class)
			.single());
	}

	private PaymentGateway requireConfigured() {
		PaymentGateway gateway = active.get();
		if (!gateway.configured()) {
			throw new ServiceUnavailableException("Online payment is not set up yet.", NOT_CONFIGURED);
		}
		return gateway;
	}

}
