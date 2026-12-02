package com.projectbrain.billing;

import java.util.List;

import org.springframework.beans.factory.annotation.Value;
import org.springframework.stereotype.Component;

/** The gateway chosen by {@code payments.gateway}. An unknown name stops the app at startup. */
@Component
class ActivePaymentGateway {

	private final PaymentGateway gateway;

	ActivePaymentGateway(List<PaymentGateway> gateways, @Value("${payments.gateway:none}") String name) {
		this.gateway = gateways.stream()
			.filter(g -> g.name().equals(name))
			.findFirst()
			.orElseThrow(() -> new IllegalStateException(
					"payments.gateway is '" + name + "', but no payment gateway with that name exists. Use 'none'."));
	}

	PaymentGateway get() {
		return gateway;
	}

}
