package com.projectbrain.crm;

import java.util.List;
import java.util.Map;
import java.util.Optional;
import java.util.UUID;

import com.projectbrain.crm.ClientStore.ContactView;
import com.projectbrain.crm.api.ClientDirectory;
import org.springframework.stereotype.Component;

@Component
class ClientDirectoryImpl implements ClientDirectory {

	private final ClientStore clients;

	private final CrmStore crm;

	ClientDirectoryImpl(ClientStore clients, CrmStore crm) {
		this.clients = clients;
		this.crm = crm;
	}

	@Override
	public Optional<ClientRef> clientOfProject(UUID orgId, UUID projectId) {
		return clients.clientOfProject(orgId, projectId);
	}

	@Override
	public Optional<ClientRef> client(UUID orgId, UUID clientId) {
		return clients.clientRef(orgId, clientId);
	}

	@Override
	public List<ContactRef> contacts(UUID orgId, UUID clientId) {
		return clients.contacts(orgId, clientId).stream().map(ContactView::ref).toList();
	}

	@Override
	public Optional<ContactRef> contact(UUID orgId, UUID contactId) {
		return clients.contact(orgId, contactId).map(ContactView::ref);
	}

	@Override
	public Optional<OpportunityRef> opportunity(UUID orgId, UUID opportunityId) {
		return crm.findOpportunity(orgId, opportunityId)
			.map(o -> new OpportunityRef(o.id(), o.leadId(), o.clientId(), o.title(), o.currency()));
	}

	@Override
	public Map<UUID, String> clientNamesByProject(UUID orgId) {
		return clients.clientNamesByProject(orgId);
	}

}
