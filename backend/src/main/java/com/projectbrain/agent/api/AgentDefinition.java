package com.projectbrain.agent.api;

import java.util.UUID;

public record AgentDefinition(UUID id, String key, String name, String description, UUID approverJobRoleId,
		boolean isStandard, boolean active, UUID currentVersionId) {
}
