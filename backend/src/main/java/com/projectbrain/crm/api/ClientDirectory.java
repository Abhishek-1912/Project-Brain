package com.projectbrain.crm.api;

import java.util.List;
import java.util.Map;
import java.util.Optional;
import java.util.UUID;

/** Clients as other modules see them. Every method must run inside an organization transaction. */
public interface ClientDirectory {

	Optional<ClientRef> clientOfProject(UUID orgId, UUID projectId);

	Optional<ClientRef> client(UUID orgId, UUID clientId);

	List<ContactRef> contacts(UUID orgId, UUID clientId);

	Optional<ContactRef> contact(UUID orgId, UUID contactId);

	Optional<OpportunityRef> opportunity(UUID orgId, UUID opportunityId);

	/** The name of the client each linked project belongs to, in one query. Projects with no client are absent. */
	Map<UUID, String> clientNamesByProject(UUID orgId);

	record ClientRef(UUID id, String name, boolean active, String billingAddress, String taxId) {
	}

	record ContactRef(UUID id, UUID clientId, String name, String email) {
	}

	record OpportunityRef(UUID id, UUID leadId, UUID clientId, String title, String currency) {
	}

}
