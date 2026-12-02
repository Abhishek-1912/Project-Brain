package com.projectbrain.profitability;

import java.math.BigDecimal;
import java.time.LocalDate;
import java.util.List;
import java.util.UUID;

import com.projectbrain.profitability.CostEntryService.Input;
import com.projectbrain.profitability.CostEntryStore.CostEntry;
import jakarta.validation.Valid;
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
import org.springframework.web.bind.annotation.ResponseStatus;
import org.springframework.web.bind.annotation.RestController;

@RestController
@RequestMapping("/api/v1/organizations/{orgId}")
class CostEntryController {

	private final CostEntryService entries;

	CostEntryController(CostEntryService entries) {
		this.entries = entries;
	}

	@GetMapping("/projects/{projectId}/cost-entries")
	List<CostEntryView> list(@PathVariable UUID orgId, @PathVariable UUID projectId) {
		return entries.list(orgId, projectId).stream().map(CostEntryView::of).toList();
	}

	@PostMapping("/projects/{projectId}/cost-entries")
	@ResponseStatus(HttpStatus.CREATED)
	CostEntryView create(@PathVariable UUID orgId, @PathVariable UUID projectId, @Valid @RequestBody CreateRequest request) {
		return CostEntryView.of(entries.create(orgId, projectId, request.input()));
	}

	@PutMapping("/cost-entries/{id}")
	CostEntryView update(@PathVariable UUID orgId, @PathVariable UUID id, @Valid @RequestBody EditRequest request) {
		return CostEntryView.of(entries.update(orgId, id, request.input(), request.version()));
	}

	@DeleteMapping("/cost-entries/{id}")
	@ResponseStatus(HttpStatus.NO_CONTENT)
	void delete(@PathVariable UUID orgId, @PathVariable UUID id) {
		entries.delete(orgId, id);
	}

	record CreateRequest(@NotNull LocalDate incurredOn, @NotNull @Pattern(regexp = "DEVELOPER|INFRASTRUCTURE|OTHER") String kind,
			@NotBlank @Size(max = 200) String note,
			@DecimalMin(value = "0", inclusive = false) @Digits(integer = 12, fraction = 2) BigDecimal amount,
			@DecimalMin(value = "0", inclusive = false) @Digits(integer = 4, fraction = 2) BigDecimal hours,
			@DecimalMin("0") @Digits(integer = 6, fraction = 2) BigDecimal hourlyRate) {

		Input input() {
			return new Input(incurredOn, kind, note.strip(), hours, hourlyRate, amount);
		}

	}

	record EditRequest(@NotNull LocalDate incurredOn, @NotNull @Pattern(regexp = "DEVELOPER|INFRASTRUCTURE|OTHER") String kind,
			@NotBlank @Size(max = 200) String note,
			@DecimalMin(value = "0", inclusive = false) @Digits(integer = 12, fraction = 2) BigDecimal amount,
			@DecimalMin(value = "0", inclusive = false) @Digits(integer = 4, fraction = 2) BigDecimal hours,
			@DecimalMin("0") @Digits(integer = 6, fraction = 2) BigDecimal hourlyRate, @NotNull Long version) {

		Input input() {
			return new Input(incurredOn, kind, note.strip(), hours, hourlyRate, amount);
		}

	}

	record CostEntryView(UUID id, UUID projectId, LocalDate incurredOn, String kind, String note, String hours,
			String hourlyRate, String amount, long version) {

		static CostEntryView of(CostEntry e) {
			return new CostEntryView(e.id(), e.projectId(), e.incurredOn(), e.kind(), e.note(),
					ProfitabilityText.money(e.hours()), ProfitabilityText.money(e.hourlyRate()),
					ProfitabilityText.money(e.amount()), e.version());
		}

	}

}
