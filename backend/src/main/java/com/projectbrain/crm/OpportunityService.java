package com.projectbrain.crm;

import java.util.Map;
import java.util.UUID;

import com.projectbrain.audit.api.AuditLog;
import com.projectbrain.crm.CrmStore.OpportunityFields;
import com.projectbrain.crm.CrmViews.OpportunityView;
import com.projectbrain.identity.api.CurrentUserProvider;
import com.projectbrain.organization.api.OrgTx;
import com.projectbrain.organization.api.Permission;
import com.projectbrain.shared.web.ConflictException;
import com.projectbrain.shared.web.NotFoundException;
import com.projectbrain.shared.web.UnprocessableException;
import org.springframework.stereotype.Service;

/** Opportunities: possible work for a lead or a client. Part B attaches proposals to them. */
@Service
class OpportunityService {

	private final CrmStore crm;

	private final OrgTx orgTx;

	private final CurrentUserProvider currentUser;

	private final AuditLog auditLog;

	OpportunityService(CrmStore crm, OrgTx orgTx, CurrentUserProvider currentUser, AuditLog auditLog) {
		this.crm = crm;
		this.orgTx = orgTx;
		this.currentUser = currentUser;
		this.auditLog = auditLog;
	}

	OpportunityView create(UUID orgId, UUID leadId, UUID clientId, OpportunityFields fields) {
		UUID actor = currentUser.get().id();
		return orgTx.inOrg(orgId, Permission.MANAGE_CRM, () -> {
			if ((leadId == null) == (clientId == null)) {
				throw new UnprocessableException("Choose a lead or a client.");
			}
			if (leadId != null) {
				crm.requireLead(orgId, leadId);
			}
			else {
				crm.requireClient(orgId, clientId);
			}
			OpportunityFields clean = clean(fields);
			requireProjectOfClient(orgId, clientId, clean.projectId());
			UUID id = UUID.randomUUID();
			crm.insertOpportunity(orgId, id, leadId, clientId, clean, actor);
			auditLog.record(orgId, "OPPORTUNITY_CREATED", "OPPORTUNITY", id, Map.of("stage", clean.stage()));
			return crm.findOpportunity(orgId, id).orElseThrow();
		});
	}

	OpportunityView update(UUID orgId, UUID id, OpportunityFields fields, long version) {
		return orgTx.inOrg(orgId, Permission.MANAGE_CRM, () -> {
			OpportunityView current = crm.lockOpportunity(orgId, id)
				.orElseThrow(() -> new NotFoundException("Opportunity not found."));
			if (current.version() != version) {
				throw new ConflictException("The opportunity was changed by someone else. Reload and try again.");
			}
			OpportunityFields clean = clean(fields);
			requireProjectOfClient(orgId, current.clientId(), clean.projectId());
			crm.updateOpportunity(orgId, id, clean);
			auditLog.record(orgId, "OPPORTUNITY_UPDATED", "OPPORTUNITY", id, Map.of("stage", clean.stage()));
			return crm.findOpportunity(orgId, id).orElseThrow();
		});
	}

	private void requireProjectOfClient(UUID orgId, UUID clientId, UUID projectId) {
		if (projectId != null && (clientId == null || !crm.projectLinkedTo(orgId, clientId, projectId))) {
			throw new UnprocessableException("Link this project to the same client first.");
		}
	}

	private static OpportunityFields clean(OpportunityFields f) {
		return new OpportunityFields(CrmViews.clean(f.title()), f.estimatedValue(),
				f.currency() == null ? "INR" : f.currency(), f.stage() == null ? "OPEN" : f.stage(),
				f.expectedCloseDate(), f.projectId());
	}

}
