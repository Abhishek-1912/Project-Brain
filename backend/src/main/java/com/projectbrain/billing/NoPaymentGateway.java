package com.projectbrain.billing;

import java.math.BigDecimal;
import java.util.Map;
import java.util.Optional;
import java.util.UUID;

import org.springframework.stereotype.Component;

/** The default: online payment is switched off until a real gateway and its keys are added. */
@Component
class NoPaymentGateway implements PaymentGateway {

	@Override
	public String name() {
		return "none";
	}

	@Override
	public boolean configured() {
		return false;
	}

	@Override
	public CreatedOrder createOrder(UUID invoiceId, BigDecimal amount, String currency) {
		throw new IllegalStateException("Online payment is not set up.");
	}

	@Override
	public boolean verifyCheckout(String gatewayOrderId, String gatewayPaymentId, String signature) {
		throw new IllegalStateException("Online payment is not set up.");
	}

	@Override
	public Optional<WebhookPayment> parseWebhook(byte[] body, Map<String, String> headers) {
		throw new IllegalStateException("Online payment is not set up.");
	}

}
