package com.projectbrain.billing;

import java.util.Collections;
import java.util.HashMap;
import java.util.Map;

import jakarta.servlet.http.HttpServletRequest;
import org.springframework.http.ResponseEntity;
import org.springframework.web.bind.annotation.PathVariable;
import org.springframework.web.bind.annotation.PostMapping;
import org.springframework.web.bind.annotation.RequestBody;
import org.springframework.web.bind.annotation.RestController;

/** The payment gateway calls this without signing in. The gateway implementation checks the signature. */
@RestController
class PaymentWebhookController {

	private final GatewayPaymentService payments;

	PaymentWebhookController(GatewayPaymentService payments) {
		this.payments = payments;
	}

	@PostMapping("/api/v1/payments/webhooks/{gateway}")
	ResponseEntity<Void> receive(@PathVariable String gateway, @RequestBody(required = false) byte[] body,
			HttpServletRequest request) {
		Map<String, String> headers = new HashMap<>();
		for (String name : Collections.list(request.getHeaderNames())) {
			headers.put(name.toLowerCase(), request.getHeader(name));
		}
		int status = payments.webhook(gateway, body == null ? new byte[0] : body, headers);
		return ResponseEntity.status(status).build();
	}

}
