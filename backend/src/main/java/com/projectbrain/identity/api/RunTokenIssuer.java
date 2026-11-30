package com.projectbrain.identity.api;

import java.time.Instant;
import java.util.Set;
import java.util.UUID;

/**
 * Short-lived, read-only MCP tokens for one agent run. Both methods must run inside a transaction whose row-level
 * security context is the token's user in that organization.
 */
public interface RunTokenIssuer {

	/** Returns the secret, which is never stored and cannot be read again. */
	String issue(UUID orgId, UUID userId, UUID runId, Set<String> allowedTools, Instant expiresAt);

	void revokeForRun(UUID orgId, UUID runId);

}
