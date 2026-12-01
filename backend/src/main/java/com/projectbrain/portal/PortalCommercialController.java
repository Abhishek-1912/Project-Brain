package com.projectbrain.portal;

import java.util.List;
import java.util.UUID;

import com.projectbrain.billing.api.PortalBilling;
import com.projectbrain.billing.api.PortalBilling.CreatedPaymentOrder;
import com.projectbrain.billing.api.PortalBilling.PortalInvoice;
import com.projectbrain.commercial.api.PortalContracts;
import com.projectbrain.commercial.api.PortalContracts.PortalContract;
import com.projectbrain.shared.web.ConflictException;
import com.projectbrain.shared.web.NotFoundException;
import com.projectbrain.shared.web.UnprocessableException;
import jakarta.validation.Valid;
import jakarta.validation.constraints.NotBlank;
import jakarta.validation.constraints.NotNull;
import jakarta.validation.constraints.Pattern;
import jakarta.validation.constraints.Size;
import org.springframework.web.bind.annotation.GetMapping;
import org.springframework.web.bind.annotation.PathVariable;
import org.springframework.web.bind.annotation.PostMapping;
import org.springframework.web.bind.annotation.RequestBody;
import org.springframework.web.bind.annotation.RequestMapping;
import org.springframework.web.bind.annotation.RequestParam;
import org.springframework.web.bind.annotation.RestController;

/** Contracts and invoices in the client portal. Every request runs in PortalTx; anything not visible is 404. */
@RestController
@RequestMapping("/api/v1/portal/clients/{clientId}")
class PortalCommercialController {

	private final PortalTx portalTx;

	private final PortalContracts contracts;

	private final PortalBilling billing;

	PortalCommercialController(PortalTx portalTx, PortalContracts contracts, PortalBilling billing) {
		this.portalTx = portalTx;
		this.contracts = contracts;
		this.billing = billing;
	}

	@GetMapping("/contracts")
	List<PortalContract> contracts(@PathVariable UUID clientId, @RequestParam(required = false) UUID projectId) {
		return portalTx.inClient(clientId, () -> contracts.contracts(projectId));
	}

	@GetMapping("/contracts/{contractId}")
	PortalContract contract(@PathVariable UUID clientId, @PathVariable UUID contractId) {
		return portalTx.inClient(clientId,
				() -> contracts.contract(contractId).orElseThrow(() -> new NotFoundException("Not found.")));
	}

	@PostMapping("/contracts/{contractId}/decision")
	PortalContract decide(@PathVariable UUID clientId, @PathVariable UUID contractId,
			@Valid @RequestBody DecisionRequest request) {
		boolean accept = "ACCEPT".equals(request.decision());
		String comment = request.comment() == null ? null : request.comment().strip();
		if (!accept && (comment == null || comment.isEmpty())) {
			throw new UnprocessableException("Say what needs to change.");
		}
		return portalTx.inClient(clientId, () -> {
			switch (contracts.decide(contractId, request.number(), accept, comment)) {
				case "OK" -> {
				}
				case "STALE" -> throw new ConflictException("This contract changed. Reload to see the latest version.");
				default -> throw new NotFoundException("Not found.");
			}
			return contracts.contract(contractId).orElseThrow(() -> new NotFoundException("Not found."));
		});
	}

	@GetMapping("/invoices")
	List<PortalInvoice> invoices(@PathVariable UUID clientId, @RequestParam(required = false) UUID projectId) {
		return portalTx.inClient(clientId, () -> billing.invoices(projectId));
	}

	@GetMapping("/invoices/{invoiceId}")
	PortalInvoice invoice(@PathVariable UUID clientId, @PathVariable UUID invoiceId) {
		return portalTx.inClient(clientId,
				() -> billing.invoice(invoiceId).orElseThrow(() -> new NotFoundException("Not found.")));
	}

	@PostMapping("/invoices/{invoiceId}/payment-orders")
	CreatedPaymentOrder createPaymentOrder(@PathVariable UUID clientId, @PathVariable UUID invoiceId) {
		return portalTx.inClient(clientId, () -> billing.createPaymentOrder(invoiceId));
	}

	/**
	 * The browser sends back what the checkout returned. {@code orderId} is the gateway order id. The payment is recorded
	 * in its own transaction, then the invoice is read back for this client.
	 */
	@PostMapping("/invoices/{invoiceId}/payment-orders/{orderId}/confirm")
	PortalInvoice confirm(@PathVariable UUID clientId, @PathVariable UUID invoiceId, @PathVariable String orderId,
			@Valid @RequestBody ConfirmRequest request) {
		portalTx.inClient(clientId,
				() -> billing.invoice(invoiceId).orElseThrow(() -> new NotFoundException("Not found.")));
		billing.confirmPayment(orderId, request.gatewayPaymentId(), request.signature());
		return invoice(clientId, invoiceId);
	}

	record ConfirmRequest(@NotBlank @Size(max = 100) String gatewayPaymentId, @NotBlank @Size(max = 500) String signature) {
	}

	record DecisionRequest(@NotNull @Pattern(regexp = "ACCEPT|REQUEST_CHANGES") String decision,
			@NotNull Integer number, @Size(max = 4000) String comment) {
	}

}
