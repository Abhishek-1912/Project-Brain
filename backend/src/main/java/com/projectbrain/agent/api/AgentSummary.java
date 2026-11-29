package com.projectbrain.agent.api;

import java.util.UUID;

public record AgentSummary(UUID id, String key, String name, boolean isStandard, String outputKind,
		UUID currentVersionId) {
}
