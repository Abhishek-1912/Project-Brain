package com.projectbrain;

import java.math.BigDecimal;
import java.util.Map;
import java.util.Optional;
import java.util.UUID;

import com.projectbrain.billing.PaymentGateway;
import org.springframework.stereotype.Component;
import tools.jackson.databind.JsonNode;
import tools.jackson.databind.json.JsonMapper;

/**
 * A test-only gateway, chosen with {@code payments.gateway=fake}. A checkout signature is valid when it is
 * {@code ok:<order>:<payment>}; a webhook is valid with header {@code x-fake-signature: ok}.
 */
@Component
public class FakePaymentGateway implements PaymentGateway {

	private static final JsonMapper JSON = JsonMapper.builder().build();

	@Override
	public String name() {
		return "fake";
	}

	@Override
	public boolean configured() {
		return true;
	}

	@Override
	public CreatedOrder createOrder(UUID invoiceId, BigDecimal amount, String currency) {
		return new CreatedOrder("order_" + UUID.randomUUID(), "fake_public_key");
	}

	@Override
	public boolean verifyCheckout(String gatewayOrderId, String gatewayPaymentId, String signature) {
		return ("ok:" + gatewayOrderId + ":" + gatewayPaymentId).equals(signature);
	}

	@Override
	public Optional<WebhookPayment> parseWebhook(byte[] body, Map<String, String> headers) {
		if (!"ok".equals(headers.get("x-fake-signature"))) {
			return Optional.empty();
		}
		JsonNode node = JSON.readTree(body);
		return Optional.of(new WebhookPayment(node.get("orderId").asString(), node.get("paymentId").asString(),
				new BigDecimal(node.get("amount").asString())));
	}

}
