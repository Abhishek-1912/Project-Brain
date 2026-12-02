package com.projectbrain.profitability;

import java.util.HashMap;
import java.util.Map;
import java.util.UUID;

import com.projectbrain.audit.api.AuditLog;
import com.projectbrain.billing.api.Money;
import com.projectbrain.identity.api.CurrentUserProvider;
import com.projectbrain.organization.api.OrgTx;
import com.projectbrain.organization.api.Permission;
import com.projectbrain.profitability.EstimateStore.Estimate;
import com.projectbrain.project.api.ProjectLookup;
import com.projectbrain.shared.web.ConflictException;
import org.springframework.stereotype.Service;

/** What the developer expected a project's developer, infrastructure and AI cost to be, in rupees. Owner and Admin. */
@Service
class EstimateService {

	private final EstimateStore store;

	private final ProjectLookup projects;

	private final OrgTx orgTx;

	private final CurrentUserProvider currentUser;

	private final AuditLog auditLog;

	EstimateService(EstimateStore store, ProjectLookup projects, OrgTx orgTx, CurrentUserProvider currentUser,
			AuditLog auditLog) {
		this.store = store;
		this.projects = projects;
		this.orgTx = orgTx;
		this.currentUser = currentUser;
		this.auditLog = auditLog;
	}

	Estimate get(UUID orgId, UUID projectId) {
		return orgTx.inOrg(orgId, Permission.MANAGE_COMMERCIAL, () -> {
			projects.requireStatus(orgId, projectId);
			return store.find(orgId, projectId).orElse(Estimate.NONE);
		});
	}

	Estimate save(UUID orgId, UUID projectId, Estimate requested, long version) {
		UUID actor = currentUser.get().id();
		Estimate clean = new Estimate(round(requested.developer()), round(requested.infrastructure()),
				round(requested.ai()), 0);
		return orgTx.inOrg(orgId, Permission.MANAGE_COMMERCIAL, () -> {
			projects.requireStatus(orgId, projectId);
			long current = store.lock(orgId, projectId).map(Estimate::version).orElse(0L);
			if (current != version) {
				throw new ConflictException("The estimates were changed by someone else. Reload and try again.");
			}
			store.save(orgId, projectId, clean, actor);
			Map<String, Object> metadata = new HashMap<>();
			metadata.put("projectId", projectId.toString());
			metadata.put("developer", ProfitabilityText.money(clean.developer()));
			metadata.put("infrastructure", ProfitabilityText.money(clean.infrastructure()));
			metadata.put("ai", ProfitabilityText.money(clean.ai()));
			auditLog.record(orgId, "PROJECT_ESTIMATE_UPDATED", "PROJECT", projectId, metadata);
			return store.find(orgId, projectId).orElseThrow();
		});
	}

	private static java.math.BigDecimal round(java.math.BigDecimal value) {
		return value == null ? null : Money.requireInRange(Money.round(value));
	}

}
