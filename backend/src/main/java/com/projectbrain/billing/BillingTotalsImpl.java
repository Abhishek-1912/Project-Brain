package com.projectbrain.billing;

import java.math.BigDecimal;
import java.util.UUID;

import com.projectbrain.billing.api.BillingTotals;
import org.springframework.stereotype.Component;

@Component
class BillingTotalsImpl implements BillingTotals {

	private final InvoiceStore store;

	private final BillingSettingsStore settings;

	BillingTotalsImpl(InvoiceStore store, BillingSettingsStore settings) {
		this.store = store;
		this.settings = settings;
	}

	@Override
	public ProjectRevenue projectRevenue(UUID orgId, UUID projectId) {
		return store.revenue(orgId, projectId)
			.stream()
			.findFirst()
			.map(r -> new ProjectRevenue(r.currency(), r.subtotal(), r.total(), r.received()))
			.orElseGet(() -> new ProjectRevenue(settings.find(orgId).defaultCurrency(), BigDecimal.ZERO,
					BigDecimal.ZERO, BigDecimal.ZERO));
	}

}
