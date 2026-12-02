package com.projectbrain.billing;

import java.math.BigDecimal;
import java.time.LocalDate;
import java.util.List;
import java.util.UUID;

import com.projectbrain.billing.InvoiceStore.Fields;
import com.projectbrain.billing.InvoiceStore.LineInput;
import jakarta.validation.Valid;
import jakarta.validation.constraints.DecimalMax;
import jakarta.validation.constraints.DecimalMin;
import jakarta.validation.constraints.Digits;
import jakarta.validation.constraints.NotBlank;
import jakarta.validation.constraints.NotNull;
import jakarta.validation.constraints.Pattern;
import jakarta.validation.constraints.Size;
import org.springframework.http.HttpStatus;
import org.springframework.web.bind.annotation.DeleteMapping;
import org.springframework.web.bind.annotation.GetMapping;
import org.springframework.web.bind.annotation.PathVariable;
import org.springframework.web.bind.annotation.PostMapping;
import org.springframework.web.bind.annotation.PutMapping;
import org.springframework.web.bind.annotation.RequestBody;
import org.springframework.web.bind.annotation.RequestMapping;
import org.springframework.web.bind.annotation.RequestParam;
import org.springframework.web.bind.annotation.ResponseStatus;
import org.springframework.web.bind.annotation.RestController;

@RestController
@RequestMapping("/api/v1/organizations/{orgId}")
class InvoiceController {

	private final InvoiceService invoices;

	InvoiceController(InvoiceService invoices) {
		this.invoices = invoices;
	}

	@GetMapping("/invoices")
	List<InvoiceView> list(@PathVariable UUID orgId, @RequestParam(required = false) UUID clientId,
			@RequestParam(required = false) UUID projectId,
			@RequestParam(required = false) @Pattern(regexp = "DRAFT|SENT|PARTLY_PAID|PAID|CANCELLED") String status,
			@RequestParam(defaultValue = "false") boolean overdue) {
		return invoices.list(orgId, clientId, projectId, status, overdue);
	}

	@PostMapping("/invoices")
	@ResponseStatus(HttpStatus.CREATED)
	InvoiceView create(@PathVariable UUID orgId, @Valid @RequestBody CreateRequest request) {
		return invoices.create(orgId, request.projectId(), request.fields());
	}

	@PostMapping("/contracts/{contractId}/milestones/{milestoneId}/invoice")
	@ResponseStatus(HttpStatus.CREATED)
	InvoiceView createFromMilestone(@PathVariable UUID orgId, @PathVariable UUID contractId,
			@PathVariable UUID milestoneId) {
		return invoices.createFromMilestone(orgId, contractId, milestoneId);
	}

	@GetMapping("/invoices/{id}")
	InvoiceView get(@PathVariable UUID orgId, @PathVariable UUID id) {
		return invoices.get(orgId, id);
	}

	@PutMapping("/invoices/{id}")
	InvoiceView update(@PathVariable UUID orgId, @PathVariable UUID id, @Valid @RequestBody EditRequest request) {
		return invoices.update(orgId, id, request.fields(), request.version());
	}

	@DeleteMapping("/invoices/{id}")
	@ResponseStatus(HttpStatus.NO_CONTENT)
	void delete(@PathVariable UUID orgId, @PathVariable UUID id) {
		invoices.delete(orgId, id);
	}

	@PostMapping("/invoices/{id}/send")
	InvoiceView send(@PathVariable UUID orgId, @PathVariable UUID id) {
		return invoices.send(orgId, id);
	}

	@PostMapping("/invoices/{id}/cancel")
	InvoiceView cancel(@PathVariable UUID orgId, @PathVariable UUID id, @Valid @RequestBody ReasonRequest request) {
		return invoices.cancel(orgId, id, request.reason());
	}

	record ReasonRequest(@Size(max = 4000) String reason) {
	}

	record LineRequest(@NotBlank @Size(max = 500) String description,
			@NotNull @DecimalMin(value = "0", inclusive = false) @Digits(integer = 8, fraction = 2) BigDecimal quantity,
			@NotNull @DecimalMin("0") @Digits(integer = 12, fraction = 2) BigDecimal unitPrice) {

		LineInput input() {
			return new LineInput(description.strip(), quantity, unitPrice);
		}

	}

	record CreateRequest(@NotNull UUID projectId, @NotNull @Pattern(regexp = "[A-Z]{3}") String currency,
			LocalDate dueDate, @Size(max = 10000) String notes, @Size(min = 1, max = 40) String taxLabel,
			@DecimalMin("0") @DecimalMax("100") @Digits(integer = 3, fraction = 2) BigDecimal taxPercent,
			@NotNull @Size(min = 1, max = 100) List<@Valid @NotNull LineRequest> lines) {

		Fields fields() {
			return InvoiceController.fields(currency, dueDate, notes, taxLabel, taxPercent, lines);
		}

	}

	record EditRequest(@NotNull @Pattern(regexp = "[A-Z]{3}") String currency, LocalDate dueDate,
			@Size(max = 10000) String notes, @Size(min = 1, max = 40) String taxLabel,
			@DecimalMin("0") @DecimalMax("100") @Digits(integer = 3, fraction = 2) BigDecimal taxPercent,
			@NotNull @Size(min = 1, max = 100) List<@Valid @NotNull LineRequest> lines, @NotNull Long version) {

		Fields fields() {
			return InvoiceController.fields(currency, dueDate, notes, taxLabel, taxPercent, lines);
		}

	}

	private static Fields fields(String currency, LocalDate dueDate, String notes, String taxLabel,
			BigDecimal taxPercent, List<LineRequest> lines) {
		return new Fields(currency, dueDate, BillingText.clean(notes), BillingText.clean(taxLabel), taxPercent,
				lines.stream().map(LineRequest::input).toList());
	}

}
