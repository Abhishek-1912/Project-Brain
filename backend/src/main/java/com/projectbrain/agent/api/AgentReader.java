package com.projectbrain.agent.api;

import java.util.List;
import java.util.Optional;
import java.util.UUID;

/** Every method must run inside an organization transaction. */
public interface AgentReader {

	/** Active agents whose work this job role approves, standard agents first. */
	List<AgentSummary> activeForJobRole(UUID orgId, UUID jobRoleId);

	/** Throws 404 when the version is not in this organization. */
	AgentVersion version(UUID orgId, UUID versionId);

	Optional<AgentDefinition> find(UUID orgId, UUID agentId);

}
