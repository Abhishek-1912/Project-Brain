package com.projectbrain.crm;

import java.util.Map;
import java.util.UUID;

import com.projectbrain.audit.api.AuditLog;
import com.projectbrain.crm.ClientStore.ClientView;
import com.projectbrain.crm.ClientStore.ContactFields;
import com.projectbrain.crm.CrmViews.LeadView;
import com.projectbrain.identity.api.CurrentUserProvider;
import com.projectbrain.organization.api.OrgTx;
import com.projectbrain.organization.api.Permission;
import com.projectbrain.shared.web.ConflictException;
import com.projectbrain.shared.web.NotFoundException;
import com.projectbrain.shared.web.UnprocessableException;
import org.springframework.stereotype.Service;

/** Turns a lead into a client in one step, keeping its opportunities and follow-ups. */
@Service
class ConvertLeadService {

	private final LeadStore leads;

	private final ClientStore clients;

	private final ClientService clientService;

	private final CrmStore crm;

	private final OrgTx orgTx;

	private final CurrentUserProvider currentUser;

	private final AuditLog auditLog;

	ConvertLeadService(LeadStore leads, ClientStore clients, ClientService clientService, CrmStore crm, OrgTx orgTx,
			CurrentUserProvider currentUser, AuditLog auditLog) {
		this.leads = leads;
		this.clients = clients;
		this.clientService = clientService;
		this.crm = crm;
		this.orgTx = orgTx;
		this.currentUser = currentUser;
		this.auditLog = auditLog;
	}

	/** With neither a name nor an existing client, the new client takes the lead's company name. */
	ClientView convert(UUID orgId, UUID leadId, String clientName, UUID existingClientId) {
		UUID actor = currentUser.get().id();
		return orgTx.inOrg(orgId, Permission.MANAGE_CRM, () -> {
			LeadView lead = leads.lock(orgId, leadId).orElseThrow(() -> new NotFoundException("Lead not found."));
			if ("WON".equals(lead.status())) {
				throw new ConflictException("This lead is already a client.");
			}
			String name = CrmViews.clean(clientName);
			if (existingClientId != null && name != null) {
				throw new UnprocessableException("Choose a new name or an existing client, not both.");
			}
			UUID clientId;
			boolean created = existingClientId == null;
			if (created) {
				clientId = UUID.randomUUID();
				clientService.insert(orgId, clientId, name == null ? lead.companyName() : name, null, leadId, actor);
			}
			else {
				clientId = clientService.require(orgId, existingClientId).id();
			}
			if (lead.contactName() != null) {
				clients.insertContact(orgId, UUID.randomUUID(), clientId,
						new ContactFields(lead.contactName(), lead.email(), lead.phone(), null));
			}
			crm.moveToClient(orgId, leadId, clientId);
			leads.markWon(orgId, leadId, clientId);
			auditLog.record(orgId, "LEAD_CONVERTED", "LEAD", leadId,
					Map.of("clientId", clientId.toString(), "newClient", created));
			return clientService.require(orgId, clientId);
		});
	}

}
