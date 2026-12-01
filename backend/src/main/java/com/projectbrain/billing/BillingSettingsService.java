package com.projectbrain.billing;

import java.util.Map;
import java.util.UUID;

import com.projectbrain.audit.api.AuditLog;
import com.projectbrain.billing.BillingSettingsStore.Settings;
import com.projectbrain.identity.api.CurrentUserProvider;
import com.projectbrain.organization.api.OrgTx;
import com.projectbrain.organization.api.Permission;
import com.projectbrain.shared.web.ConflictException;
import com.projectbrain.shared.web.UnprocessableException;
import org.springframework.stereotype.Service;

/** The seller details shown on quotations, contracts and invoices. Owner and Admin read; only the Owner edits. */
@Service
class BillingSettingsService {

	private final BillingSettingsStore store;

	private final OrgTx orgTx;

	private final CurrentUserProvider currentUser;

	private final AuditLog auditLog;

	BillingSettingsService(BillingSettingsStore store, OrgTx orgTx, CurrentUserProvider currentUser, AuditLog auditLog) {
		this.store = store;
		this.orgTx = orgTx;
		this.currentUser = currentUser;
		this.auditLog = auditLog;
	}

	Settings get(UUID orgId) {
		return orgTx.inOrg(orgId, Permission.MANAGE_COMMERCIAL, () -> store.find(orgId));
	}

	Settings update(UUID orgId, Settings requested, long version) {
		UUID actor = currentUser.get().id();
		if ((requested.defaultTaxLabel() == null) != (requested.defaultTaxPercent() == null)) {
			throw new UnprocessableException("Give both a tax label and a tax percent, or neither.");
		}
		return orgTx.inOrg(orgId, Permission.APPROVE_COMMERCIAL, () -> {
			long current = store.lock(orgId).map(Settings::version).orElse(0L);
			if (current != version) {
				throw new ConflictException("The billing settings were changed by someone else. Reload and try again.");
			}
			store.save(orgId, requested, actor);
			auditLog.record(orgId, "BILLING_SETTINGS_UPDATED", "ORGANIZATION", orgId, Map.of());
			return store.find(orgId);
		});
	}

}
