package com.projectbrain.crm;

import java.util.ArrayList;
import java.util.List;
import java.util.Map;
import java.util.Objects;
import java.util.UUID;

import com.projectbrain.audit.api.AuditLog;
import com.projectbrain.crm.CrmViews.LeadDetail;
import com.projectbrain.crm.CrmViews.LeadView;
import com.projectbrain.crm.LeadStore.LeadFields;
import com.projectbrain.identity.api.CurrentUserProvider;
import com.projectbrain.organization.api.OrgTx;
import com.projectbrain.organization.api.Permission;
import com.projectbrain.shared.web.ConflictException;
import com.projectbrain.shared.web.NotFoundException;
import com.projectbrain.shared.web.UnprocessableException;
import org.springframework.stereotype.Service;

/** Leads: companies the team is talking to, until they become a client or are lost. */
@Service
class LeadService {

	private final LeadStore leads;

	private final CrmStore crm;

	private final OrgTx orgTx;

	private final CurrentUserProvider currentUser;

	private final AuditLog auditLog;

	LeadService(LeadStore leads, CrmStore crm, OrgTx orgTx, CurrentUserProvider currentUser, AuditLog auditLog) {
		this.leads = leads;
		this.crm = crm;
		this.orgTx = orgTx;
		this.currentUser = currentUser;
		this.auditLog = auditLog;
	}

	List<LeadView> list(UUID orgId, String status) {
		return orgTx.inOrg(orgId, Permission.MANAGE_CRM, () -> leads.list(orgId, status));
	}

	LeadDetail get(UUID orgId, UUID leadId) {
		return orgTx.inOrg(orgId, Permission.MANAGE_CRM, () -> new LeadDetail(require(orgId, leadId),
				crm.opportunitiesOfLead(orgId, leadId), crm.followUpsOfLead(orgId, leadId)));
	}

	LeadView create(UUID orgId, LeadFields fields) {
		UUID actor = currentUser.get().id();
		return orgTx.inOrg(orgId, Permission.MANAGE_CRM, () -> {
			LeadFields clean = clean(fields);
			requireMemberOwner(orgId, clean.ownerUserId());
			UUID id = UUID.randomUUID();
			leads.insert(orgId, id, clean, actor);
			auditLog.record(orgId, "LEAD_CREATED", "LEAD", id, Map.of());
			return require(orgId, id);
		});
	}

	LeadView update(UUID orgId, UUID leadId, LeadFields fields, String status, String lostReason, long version) {
		return orgTx.inOrg(orgId, Permission.MANAGE_CRM, () -> {
			LeadView lead = leads.lock(orgId, leadId).orElseThrow(() -> new NotFoundException("Lead not found."));
			if (lead.version() != version) {
				throw new ConflictException("The lead was changed by someone else. Reload and try again.");
			}
			if ("WON".equals(lead.status())) {
				throw new ConflictException("This lead is already a client.");
			}
			if ("WON".equals(status)) {
				throw new UnprocessableException("Use Convert to client to win a lead.");
			}
			String reason = "LOST".equals(status) ? CrmViews.clean(lostReason) : null;
			if ("LOST".equals(status) && reason == null) {
				throw new UnprocessableException("Give a reason for losing this lead.");
			}
			LeadFields clean = clean(fields);
			requireMemberOwner(orgId, clean.ownerUserId());
			leads.update(orgId, leadId, clean, status, reason);
			List<String> changed = changedFields(lead, clean, status, reason);
			if (!changed.isEmpty()) {
				auditLog.record(orgId, "LEAD_UPDATED", "LEAD", leadId, Map.of("changedFields", changed));
			}
			return require(orgId, leadId);
		});
	}

	private LeadView require(UUID orgId, UUID leadId) {
		return leads.find(orgId, leadId).orElseThrow(() -> new NotFoundException("Lead not found."));
	}

	private void requireMemberOwner(UUID orgId, UUID owner) {
		if (owner != null && !orgTx.isMember(orgId, owner)) {
			throw new UnprocessableException("The owner must be a member of the organization.");
		}
	}

	private static LeadFields clean(LeadFields f) {
		return new LeadFields(CrmViews.clean(f.companyName()), CrmViews.clean(f.contactName()),
				CrmViews.email(f.email()), CrmViews.clean(f.phone()), CrmViews.clean(f.source()), f.ownerUserId(),
				CrmViews.clean(f.notes()));
	}

	/** Field names only: values can hold personal details. */
	private static List<String> changedFields(LeadView old, LeadFields next, String status, String reason) {
		List<String> changed = new ArrayList<>();
		addIf(changed, "companyName", old.companyName(), next.companyName());
		addIf(changed, "contactName", old.contactName(), next.contactName());
		addIf(changed, "email", old.email(), next.email());
		addIf(changed, "phone", old.phone(), next.phone());
		addIf(changed, "source", old.source(), next.source());
		addIf(changed, "ownerUserId", old.ownerUserId(), next.ownerUserId());
		addIf(changed, "notes", old.notes(), next.notes());
		addIf(changed, "status", old.status(), status);
		addIf(changed, "lostReason", old.lostReason(), reason);
		return changed;
	}

	private static void addIf(List<String> changed, String name, Object before, Object after) {
		if (!Objects.equals(before, after)) {
			changed.add(name);
		}
	}

}
