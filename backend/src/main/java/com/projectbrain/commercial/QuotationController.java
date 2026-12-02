package com.projectbrain.commercial;

import java.math.BigDecimal;
import java.time.LocalDate;
import java.util.List;
import java.util.UUID;

import com.projectbrain.commercial.QuotationStore.Fields;
import com.projectbrain.commercial.QuotationStore.LineInput;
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
@RequestMapping("/api/v1/organizations/{orgId}/quotations")
class QuotationController {

	private final QuotationService quotations;

	QuotationController(QuotationService quotations) {
		this.quotations = quotations;
	}

	@GetMapping
	List<QuotationView> list(@PathVariable UUID orgId, @RequestParam UUID opportunityId) {
		return quotations.list(orgId, opportunityId);
	}

	@PostMapping
	@ResponseStatus(HttpStatus.CREATED)
	QuotationView create(@PathVariable UUID orgId, @Valid @RequestBody CreateRequest request) {
		return quotations.create(orgId, request.opportunityId(), request.fields());
	}

	@GetMapping("/{id}")
	QuotationView get(@PathVariable UUID orgId, @PathVariable UUID id) {
		return quotations.get(orgId, id);
	}

	@PutMapping("/{id}")
	QuotationView update(@PathVariable UUID orgId, @PathVariable UUID id, @Valid @RequestBody EditRequest request) {
		return quotations.update(orgId, id, request.fields(), request.version());
	}

	@DeleteMapping("/{id}")
	@ResponseStatus(HttpStatus.NO_CONTENT)
	void delete(@PathVariable UUID orgId, @PathVariable UUID id) {
		quotations.delete(orgId, id);
	}

	@PostMapping("/{id}/send")
	QuotationView send(@PathVariable UUID orgId, @PathVariable UUID id) {
		return quotations.send(orgId, id);
	}

	@PostMapping("/{id}/revise")
	@ResponseStatus(HttpStatus.CREATED)
	QuotationView revise(@PathVariable UUID orgId, @PathVariable UUID id) {
		return quotations.revise(orgId, id);
	}

	@PostMapping("/{id}/record-outcome")
	QuotationView recordOutcome(@PathVariable UUID orgId, @PathVariable UUID id,
			@Valid @RequestBody OutcomeRequest request) {
		return quotations.recordOutcome(orgId, id, request.outcome());
	}

	record LineRequest(@NotBlank @Size(max = 500) String description,
			@NotNull @DecimalMin(value = "0", inclusive = false) @Digits(integer = 8, fraction = 2) BigDecimal quantity,
			@NotNull @DecimalMin("0") @Digits(integer = 12, fraction = 2) BigDecimal unitPrice) {

		LineInput input() {
			return new LineInput(description.strip(), quantity, unitPrice);
		}

	}

	record CreateRequest(@NotNull UUID opportunityId, @NotBlank @Size(max = 200) String title,
			@NotNull @Pattern(regexp = "[A-Z]{3}") String currency, LocalDate validUntil, @Size(max = 10000) String notes,
			@Size(min = 1, max = 40) String taxLabel, @DecimalMin("0") @DecimalMax("100") @Digits(integer = 3, fraction = 2) BigDecimal taxPercent,
			@NotNull @Size(min = 1, max = 100) List<@Valid @NotNull LineRequest> lines) {

		Fields fields() {
			return QuotationController.fields(title, currency, validUntil, notes, taxLabel, taxPercent, lines);
		}

	}

	record EditRequest(@NotBlank @Size(max = 200) String title, @NotNull @Pattern(regexp = "[A-Z]{3}") String currency,
			LocalDate validUntil, @Size(max = 10000) String notes, @Size(min = 1, max = 40) String taxLabel,
			@DecimalMin("0") @DecimalMax("100") @Digits(integer = 3, fraction = 2) BigDecimal taxPercent,
			@NotNull @Size(min = 1, max = 100) List<@Valid @NotNull LineRequest> lines, @NotNull Long version) {

		Fields fields() {
			return QuotationController.fields(title, currency, validUntil, notes, taxLabel, taxPercent, lines);
		}

	}

	record OutcomeRequest(@NotNull @Pattern(regexp = "ACCEPTED|REJECTED") String outcome) {
	}

	private static Fields fields(String title, String currency, LocalDate validUntil, String notes, String taxLabel,
			BigDecimal taxPercent, List<LineRequest> lines) {
		return new Fields(title.strip(), currency, validUntil, CommercialViews.clean(notes),
				CommercialViews.clean(taxLabel), taxPercent, lines.stream().map(LineRequest::input).toList());
	}

}
