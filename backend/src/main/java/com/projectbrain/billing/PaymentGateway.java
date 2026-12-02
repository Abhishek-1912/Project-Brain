package com.projectbrain.billing;

import java.math.BigDecimal;
import java.util.Map;
import java.util.Optional;
import java.util.UUID;

/**
 * An online payment provider. Only Spring holds its secrets, read from environment variables that are never logged.
 * Part B ships only {@link NoPaymentGateway}; a Razorpay implementation is added once keys exist.
 */
public interface PaymentGateway {

	/** The value of {@code payments.gateway} that selects this gateway, for example {@code razorpay}. */
	String name();

	boolean configured();

	CreatedOrder createOrder(UUID invoiceId, BigDecimal amount, String currency);

	/** Checks the signature the checkout returned for this order and payment. */
	boolean verifyCheckout(String gatewayOrderId, String gatewayPaymentId, String signature);

	/** A captured payment from a webhook message, or empty when the signature is bad or the event is something else. */
	Optional<WebhookPayment> parseWebhook(byte[] body, Map<String, String> headers);

	record CreatedOrder(String gatewayOrderId, String publicKeyId) {
	}

	record WebhookPayment(String gatewayOrderId, String gatewayPaymentId, BigDecimal amount) {
	}

}
