package com.projectbrain.profitability;

import java.math.BigDecimal;
import java.util.HashMap;
import java.util.Map;
import java.util.UUID;

import com.projectbrain.audit.api.AuditLog;
import com.projectbrain.identity.api.CurrentUserProvider;
import com.projectbrain.organization.api.OrgTx;
import com.projectbrain.organization.api.Permission;
import com.projectbrain.profitability.ExchangeRateStore.Saved;
import com.projectbrain.shared.web.ConflictException;
import com.projectbrain.shared.web.UnprocessableException;
import org.springframework.stereotype.Service;

/** The dollar to rupee rate used for AI cost. No default; Owner and Admin read it, only the Owner sets it. */
@Service
class ExchangeRateService {

	private static final BigDecimal MAX = BigDecimal.valueOf(10000);

	private final ExchangeRateStore store;

	private final OrgTx orgTx;

	private final CurrentUserProvider currentUser;

	private final AuditLog auditLog;

	ExchangeRateService(ExchangeRateStore store, OrgTx orgTx, CurrentUserProvider currentUser, AuditLog auditLog) {
		this.store = store;
		this.orgTx = orgTx;
		this.currentUser = currentUser;
		this.auditLog = auditLog;
	}

	Saved get(UUID orgId) {
		return orgTx.inOrg(orgId, Permission.MANAGE_COMMERCIAL, () -> store.find(orgId));
	}

	Saved set(UUID orgId, BigDecimal rate, long version) {
		UUID actor = currentUser.get().id();
		if (rate == null || rate.signum() <= 0 || rate.compareTo(MAX) > 0) {
			throw new UnprocessableException("Give a rate above 0 and up to 10,000.");
		}
		return orgTx.inOrg(orgId, Permission.APPROVE_COMMERCIAL, () -> {
			Saved current = store.lock(orgId).orElse(new Saved(null, 0));
			if (current.version() != version) {
				throw new ConflictException("The exchange rate was changed by someone else. Reload and try again.");
			}
			store.save(orgId, rate, actor);
			Map<String, Object> metadata = new HashMap<>();
			metadata.put("oldRate", current.rate() == null ? "none" : ProfitabilityText.rate(current.rate()));
			metadata.put("newRate", ProfitabilityText.rate(rate));
			auditLog.record(orgId, "EXCHANGE_RATE_UPDATED", "ORGANIZATION", orgId, metadata);
			return store.find(orgId);
		});
	}

}
