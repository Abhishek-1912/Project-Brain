package com.projectbrain.billing;

import java.math.BigDecimal;
import java.time.LocalDate;
import java.util.UUID;

import com.projectbrain.billing.PaymentService.ManualPayment;
import jakarta.validation.Valid;
import jakarta.validation.constraints.DecimalMin;
import jakarta.validation.constraints.Digits;
import jakarta.validation.constraints.NotNull;
import jakarta.validation.constraints.Pattern;
import jakarta.validation.constraints.Size;
import org.springframework.web.bind.annotation.PathVariable;
import org.springframework.web.bind.annotation.PostMapping;
import org.springframework.web.bind.annotation.RequestBody;
import org.springframework.web.bind.annotation.RequestMapping;
import org.springframework.web.bind.annotation.RestController;

@RestController
@RequestMapping("/api/v1/organizations/{orgId}")
class PaymentController {

	private final PaymentService payments;

	PaymentController(PaymentService payments) {
		this.payments = payments;
	}

	@PostMapping("/invoices/{id}/payments")
	InvoiceView record(@PathVariable UUID orgId, @PathVariable UUID id, @Valid @RequestBody PaymentRequest request) {
		return payments.record(orgId, id, new ManualPayment(request.amount(), request.method(), request.receivedOn(),
				BillingText.clean(request.reference()), BillingText.clean(request.note())));
	}

	@PostMapping("/payments/{paymentId}/void")
	InvoiceView voidPayment(@PathVariable UUID orgId, @PathVariable UUID paymentId,
			@Valid @RequestBody InvoiceController.ReasonRequest request) {
		return payments.voidPayment(orgId, paymentId, request.reason());
	}

	record PaymentRequest(
			@NotNull @DecimalMin(value = "0", inclusive = false) @Digits(integer = 12, fraction = 2) BigDecimal amount,
			@NotNull @Pattern(regexp = "BANK_TRANSFER|UPI|CASH|CHEQUE|OTHER") String method,
			@NotNull LocalDate receivedOn, @Size(max = 100) String reference, @Size(max = 4000) String note) {
	}

}
