package com.projectbrain.identity.api;

import java.util.Optional;
import java.util.Set;
import java.util.UUID;

/** Turns a presented access token into its user, organization, and limits, if it is active. */
public interface AccessTokenResolver {

	Optional<ResolvedToken> resolve(String presented);

	/** runId and allowedTools are set only for an agent run's token. */
	record ResolvedToken(UUID tokenId, UUID userId, UUID orgId, String scope, String kind, UUID runId,
			Set<String> allowedTools) {

		public boolean isAgentRun() {
			return "AGENT_RUN".equals(kind);
		}

		/** An agent never writes, whatever its token says. */
		public boolean canWrite() {
			return !isAgentRun() && "READ_WRITE".equals(scope);
		}

		public boolean allows(String tool) {
			return !isAgentRun() || allowedTools.contains(tool);
		}

	}

}
