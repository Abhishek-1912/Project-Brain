package com.projectbrain.crm;

import java.time.LocalDate;
import java.time.OffsetDateTime;
import java.util.Map;
import java.util.Objects;
import java.util.UUID;

import com.projectbrain.audit.api.AuditLog;
import com.projectbrain.crm.CrmViews.FollowUpView;
import com.projectbrain.crm.CrmViews.OpportunityView;
import com.projectbrain.identity.api.CurrentUserProvider;
import com.projectbrain.organization.api.OrgTx;
import com.projectbrain.organization.api.Permission;
import com.projectbrain.shared.web.NotFoundException;
import com.projectbrain.shared.web.UnprocessableException;
import org.springframework.stereotype.Service;

/** Follow-ups: an append-only log of calls, emails, meetings and notes. A correction is a new entry. */
@Service
class FollowUpService {

	private final CrmStore crm;

	private final OrgTx orgTx;

	private final CurrentUserProvider currentUser;

	private final AuditLog auditLog;

	FollowUpService(CrmStore crm, OrgTx orgTx, CurrentUserProvider currentUser, AuditLog auditLog) {
		this.crm = crm;
		this.orgTx = orgTx;
		this.currentUser = currentUser;
		this.auditLog = auditLog;
	}

	FollowUpView get(UUID orgId, UUID id) {
		return orgTx.inOrg(orgId, Permission.MANAGE_CRM,
				() -> crm.findFollowUp(orgId, id).orElseThrow(() -> new NotFoundException("Follow-up not found.")));
	}

	FollowUpView log(UUID orgId, UUID leadId, UUID clientId, UUID opportunityId, String kind, String summary,
			OffsetDateTime happenedAt, LocalDate nextFollowUpOn) {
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
			if (opportunityId != null) {
				OpportunityView opportunity = crm.findOpportunity(orgId, opportunityId)
					.orElseThrow(() -> new NotFoundException("Opportunity not found."));
				if (!Objects.equals(opportunity.leadId(), leadId) || !Objects.equals(opportunity.clientId(), clientId)) {
					throw new UnprocessableException("The opportunity belongs to another lead or client.");
				}
			}
			UUID id = UUID.randomUUID();
			crm.insertFollowUp(orgId, id, leadId, clientId, opportunityId, kind, summary.strip(), happenedAt,
					nextFollowUpOn, actor);
			auditLog.record(orgId, "FOLLOW_UP_LOGGED", "FOLLOW_UP", id, Map.of("kind", kind));
			return crm.findFollowUp(orgId, id).orElseThrow();
		});
	}

}
