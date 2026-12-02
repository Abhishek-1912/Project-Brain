package com.projectbrain.billing;

import java.util.UUID;

import com.projectbrain.organization.api.OrgTx;
import com.projectbrain.organization.api.Permission;
import org.springframework.web.bind.annotation.GetMapping;
import org.springframework.web.bind.annotation.PathVariable;
import org.springframework.web.bind.annotation.RestController;

/** Tells the team whether online payment is set up. */
@RestController
class PaymentGatewayController {

	private final GatewayPaymentService payments;

	private final OrgTx orgTx;

	PaymentGatewayController(GatewayPaymentService payments, OrgTx orgTx) {
		this.payments = payments;
		this.orgTx = orgTx;
	}

	@GetMapping("/api/v1/organizations/{orgId}/payment-gateway")
	GatewayStatus status(@PathVariable UUID orgId) {
		return orgTx.inOrg(orgId, Permission.MANAGE_COMMERCIAL,
				() -> new GatewayStatus(payments.gateway().configured(), payments.gateway().name()));
	}

	record GatewayStatus(boolean configured, String name) {
	}

}
