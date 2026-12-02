package com.projectbrain.profitability;

import java.math.BigDecimal;
import java.util.UUID;

import com.projectbrain.profitability.EstimateStore.Estimate;
import jakarta.validation.Valid;
import jakarta.validation.constraints.DecimalMin;
import jakarta.validation.constraints.Digits;
import jakarta.validation.constraints.NotNull;
import org.springframework.web.bind.annotation.GetMapping;
import org.springframework.web.bind.annotation.PathVariable;
import org.springframework.web.bind.annotation.PutMapping;
import org.springframework.web.bind.annotation.RequestBody;
import org.springframework.web.bind.annotation.RequestMapping;
import org.springframework.web.bind.annotation.RestController;

@RestController
@RequestMapping("/api/v1/organizations/{orgId}/projects/{projectId}/estimates")
class EstimateController {

	private final EstimateService estimates;

	EstimateController(EstimateService estimates) {
		this.estimates = estimates;
	}

	@GetMapping
	EstimateView get(@PathVariable UUID orgId, @PathVariable UUID projectId) {
		return EstimateView.of(estimates.get(orgId, projectId));
	}

	@PutMapping
	EstimateView save(@PathVariable UUID orgId, @PathVariable UUID projectId, @Valid @RequestBody SaveRequest request) {
		return EstimateView.of(estimates.save(orgId, projectId,
				new Estimate(request.developer(), request.infrastructure(), request.ai(), 0), request.version()));
	}

	record SaveRequest(@DecimalMin("0") @Digits(integer = 12, fraction = 2) BigDecimal developer,
			@DecimalMin("0") @Digits(integer = 12, fraction = 2) BigDecimal infrastructure,
			@DecimalMin("0") @Digits(integer = 12, fraction = 2) BigDecimal ai, @NotNull Long version) {
	}

	record EstimateView(String developer, String infrastructure, String ai, long version) {

		static EstimateView of(Estimate e) {
			return new EstimateView(ProfitabilityText.money(e.developer()), ProfitabilityText.money(e.infrastructure()),
					ProfitabilityText.money(e.ai()), e.version());
		}

	}

}
