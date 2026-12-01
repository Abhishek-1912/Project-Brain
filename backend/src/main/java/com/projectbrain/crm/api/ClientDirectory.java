package com.projectbrain.crm.api;

import java.util.List;
import java.util.Optional;
import java.util.UUID;

/** Clients as other modules see them. Every method must run inside an organization transaction. */
public interface ClientDirectory {

	Optional<ClientRef> clientOfProject(UUID orgId, UUID projectId);

	Optional<ClientRef> client(UUID orgId, UUID clientId);

	List<ContactRef> contacts(UUID orgId, UUID clientId);

	Optional<ContactRef> contact(UUID orgId, UUID contactId);

	record ClientRef(UUID id, String name, boolean active, String billingAddress, String taxId) {
	}

	record ContactRef(UUID id, UUID clientId, String name, String email) {
	}

}
