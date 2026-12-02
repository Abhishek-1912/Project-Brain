package com.projectbrain.portal.api;

import java.util.Optional;
import java.util.UUID;

/** Scope versions and portal access as other modules see them. Must run inside an organization transaction. */
public interface ScopeVersions {

	Optional<ScopeVersionRef> find(UUID orgId, UUID scopeVersionId);

	/** Whether any contact of the client can sign in to the portal. */
	boolean hasPortalAccess(UUID orgId, UUID clientId);

	record ScopeVersionRef(UUID id, UUID projectId, int number, String status) {
	}

}
