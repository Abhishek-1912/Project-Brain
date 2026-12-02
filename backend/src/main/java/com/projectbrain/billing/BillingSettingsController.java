package com.projectbrain.billing;

import java.math.BigDecimal;
import java.util.UUID;

import com.projectbrain.billing.BillingSettingsStore.Settings;
import jakarta.validation.Valid;
import jakarta.validation.constraints.DecimalMax;
import jakarta.validation.constraints.DecimalMin;
import jakarta.validation.constraints.Digits;
import jakarta.validation.constraints.Max;
import jakarta.validation.constraints.Min;
import jakarta.validation.constraints.NotNull;
import jakarta.validation.constraints.Pattern;
import jakarta.validation.constraints.Size;
import org.springframework.web.bind.annotation.GetMapping;
import org.springframework.web.bind.annotation.PathVariable;
import org.springframework.web.bind.annotation.PutMapping;
import org.springframework.web.bind.annotation.RequestBody;
import org.springframework.web.bind.annotation.RequestMapping;
import org.springframework.web.bind.annotation.RestController;

@RestController
@RequestMapping("/api/v1/organizations/{orgId}/billing-settings")
class BillingSettingsController {

	private final BillingSettingsService settings;

	BillingSettingsController(BillingSettingsService settings) {
		this.settings = settings;
	}

	@GetMapping
	SettingsView get(@PathVariable UUID orgId) {
		return SettingsView.of(settings.get(orgId));
	}

	@PutMapping
	SettingsView update(@PathVariable UUID orgId, @Valid @RequestBody SettingsRequest request) {
		return SettingsView.of(settings.update(orgId, request.settings(), request.version()));
	}

	record SettingsRequest(@Size(max = 200) String legalName, @Size(max = 1000) String address,
			@Size(max = 50) String taxId, @Size(max = 4000) String paymentInstructions,
			@NotNull @Pattern(regexp = "[A-Z]{3}") String defaultCurrency, @Size(min = 1, max = 40) String defaultTaxLabel,
			@DecimalMin("0") @DecimalMax("100") @Digits(integer = 3, fraction = 2) BigDecimal defaultTaxPercent, @NotNull @Min(0) @Max(365) Integer paymentTermsDays,
			@NotNull Long version) {

		Settings settings() {
			return new Settings(BillingText.clean(legalName), BillingText.clean(address), BillingText.clean(taxId),
					BillingText.clean(paymentInstructions), defaultCurrency, BillingText.clean(defaultTaxLabel),
					defaultTaxPercent, paymentTermsDays, version);
		}

	}

	record SettingsView(String legalName, String address, String taxId, String paymentInstructions,
			String defaultCurrency, String defaultTaxLabel, String defaultTaxPercent, int paymentTermsDays,
			long version) {

		static SettingsView of(Settings s) {
			return new SettingsView(s.legalName(), s.address(), s.taxId(), s.paymentInstructions(), s.defaultCurrency(),
					s.defaultTaxLabel(), BillingText.money(s.defaultTaxPercent()), s.paymentTermsDays(), s.version());
		}

	}

}
