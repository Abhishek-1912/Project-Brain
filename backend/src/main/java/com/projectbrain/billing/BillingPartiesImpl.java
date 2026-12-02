package com.projectbrain.billing;

import java.util.UUID;

import com.projectbrain.billing.BillingSettingsStore.Settings;
import com.projectbrain.billing.api.BillingParties;
import com.projectbrain.crm.api.ClientDirectory;
import com.projectbrain.crm.api.ClientDirectory.ClientRef;
import org.springframework.stereotype.Component;

@Component
class BillingPartiesImpl implements BillingParties {

	private final BillingSettingsStore settings;

	private final ClientDirectory clients;

	BillingPartiesImpl(BillingSettingsStore settings, ClientDirectory clients) {
		this.settings = settings;
		this.clients = clients;
	}

	@Override
	public Party seller(UUID orgId) {
		Settings s = settings.find(orgId);
		String name = s.legalName() != null ? s.legalName() : settings.organizationName(orgId);
		return new Party(name, s.address(), s.taxId(), s.paymentInstructions());
	}

	@Override
	public Party buyer(UUID orgId, UUID clientId) {
		ClientRef client = clients.client(orgId, clientId).orElseThrow();
		return new Party(client.name(), client.billingAddress(), client.taxId(), null);
	}

	@Override
	public Defaults defaults(UUID orgId) {
		Settings s = settings.find(orgId);
		return new Defaults(s.defaultCurrency(), s.defaultTaxLabel(), s.defaultTaxPercent(), s.paymentTermsDays());
	}

}
