package com.projectbrain.profitability;

import java.math.BigDecimal;
import java.time.LocalDate;
import java.util.List;
import java.util.Map;
import java.util.UUID;

import com.projectbrain.audit.api.AuditLog;
import com.projectbrain.billing.api.Money;
import com.projectbrain.identity.api.CurrentUserProvider;
import com.projectbrain.organization.api.OrgTx;
import com.projectbrain.organization.api.Permission;
import com.projectbrain.profitability.CostEntryStore.CostEntry;
import com.projectbrain.profitability.CostEntryStore.Fields;
import com.projectbrain.project.api.ProjectLookup;
import com.projectbrain.shared.web.ConflictException;
import com.projectbrain.shared.web.NotFoundException;
import com.projectbrain.shared.web.UnprocessableException;
import org.springframework.stereotype.Service;

/**
 * What a project cost: developer time, infrastructure and other. A developer entry may give hours and an hourly rate,
 * and then the server works out the amount. Owner and Admin.
 */
@Service
class CostEntryService {

	private final CostEntryStore store;

	private final ProjectLookup projects;

	private final OrgTx orgTx;

	private final CurrentUserProvider currentUser;

	private final AuditLog auditLog;

	CostEntryService(CostEntryStore store, ProjectLookup projects, OrgTx orgTx, CurrentUserProvider currentUser,
			AuditLog auditLog) {
		this.store = store;
		this.projects = projects;
		this.orgTx = orgTx;
		this.currentUser = currentUser;
		this.auditLog = auditLog;
	}

	List<CostEntry> list(UUID orgId, UUID projectId) {
		return orgTx.inOrg(orgId, Permission.MANAGE_COMMERCIAL, () -> {
			projects.requireStatus(orgId, projectId);
			return store.list(orgId, projectId);
		});
	}

	CostEntry create(UUID orgId, UUID projectId, Input input) {
		UUID actor = currentUser.get().id();
		Fields fields = fields(input);
		return orgTx.inOrg(orgId, Permission.MANAGE_COMMERCIAL, () -> {
			projects.requireStatus(orgId, projectId);
			UUID id = UUID.randomUUID();
			store.insert(orgId, id, projectId, fields, actor);
			auditLog.record(orgId, "COST_ENTRY_CREATED", "COST_ENTRY", id, metadata(projectId, fields));
			return store.find(orgId, id).orElseThrow();
		});
	}

	CostEntry update(UUID orgId, UUID id, Input input, long version) {
		Fields fields = fields(input);
		return orgTx.inOrg(orgId, Permission.MANAGE_COMMERCIAL, () -> {
			CostEntry current = store.lock(orgId, id).orElseThrow(() -> new NotFoundException("Not found."));
			if (current.version() != version) {
				throw new ConflictException("The cost entry was changed by someone else. Reload and try again.");
			}
			store.update(orgId, id, fields);
			auditLog.record(orgId, "COST_ENTRY_UPDATED", "COST_ENTRY", id, metadata(current.projectId(), fields));
			return store.find(orgId, id).orElseThrow();
		});
	}

	void delete(UUID orgId, UUID id) {
		orgTx.inOrg(orgId, Permission.MANAGE_COMMERCIAL, () -> {
			CostEntry current = store.lock(orgId, id).orElseThrow(() -> new NotFoundException("Not found."));
			store.delete(orgId, id);
			auditLog.record(orgId, "COST_ENTRY_DELETED", "COST_ENTRY", id,
					Map.of("projectId", current.projectId().toString(), "kind", current.kind(), "amount",
							ProfitabilityText.money(current.amount())));
			return null;
		});
	}

	/** Works out the amount from hours and rate, or checks the given amount, and applies the rules. */
	private static Fields fields(Input input) {
		boolean hasHours = input.hours() != null;
		boolean hasRate = input.hourlyRate() != null;
		if (hasHours != hasRate) {
			throw new UnprocessableException("Give both hours and an hourly rate.");
		}
		if (hasHours && !"DEVELOPER".equals(input.kind())) {
			throw new UnprocessableException("Hours and rate are for developer time.");
		}
		if (hasHours && input.amount() != null) {
			throw new UnprocessableException("Give hours and a rate, or an amount, not both.");
		}
		if (!hasHours && input.amount() == null) {
			throw new UnprocessableException("Give an amount, or hours and a rate.");
		}
		BigDecimal amount = hasHours ? Money.round(input.hours().multiply(input.hourlyRate())) : Money.round(input.amount());
		Money.requireInRange(amount);
		if (amount.signum() <= 0) {
			throw new UnprocessableException("The amount must be more than 0.");
		}
		return new Fields(input.incurredOn(), input.kind(), input.note(), input.hours(), input.hourlyRate(), amount);
	}

	private static Map<String, Object> metadata(UUID projectId, Fields f) {
		return Map.of("projectId", projectId.toString(), "kind", f.kind(), "amount", ProfitabilityText.money(f.amount()));
	}

	record Input(LocalDate incurredOn, String kind, String note, BigDecimal hours, BigDecimal hourlyRate,
			BigDecimal amount) {
	}

}
