package com.projectbrain.profitability;

import java.math.BigDecimal;
import java.util.UUID;

import com.projectbrain.profitability.ExchangeRateStore.Saved;
import jakarta.validation.Valid;
import jakarta.validation.constraints.NotNull;
import org.springframework.web.bind.annotation.GetMapping;
import org.springframework.web.bind.annotation.PathVariable;
import org.springframework.web.bind.annotation.PutMapping;
import org.springframework.web.bind.annotation.RequestBody;
import org.springframework.web.bind.annotation.RequestMapping;
import org.springframework.web.bind.annotation.RestController;

@RestController
@RequestMapping("/api/v1/organizations/{orgId}/exchange-rate")
class ExchangeRateController {

	private final ExchangeRateService rates;

	ExchangeRateController(ExchangeRateService rates) {
		this.rates = rates;
	}

	@GetMapping
	RateView get(@PathVariable UUID orgId) {
		return RateView.of(rates.get(orgId));
	}

	@PutMapping
	RateView set(@PathVariable UUID orgId, @Valid @RequestBody SetRequest request) {
		return RateView.of(rates.set(orgId, request.usdToInr(), request.version()));
	}

	record SetRequest(@NotNull BigDecimal usdToInr, @NotNull Long version) {
	}

	record RateView(String usdToInr, long version) {

		static RateView of(Saved saved) {
			return new RateView(ProfitabilityText.rate(saved.rate()), saved.version());
		}

	}

}
