package com.projectbrain.agent.api;

import java.util.List;
import java.util.UUID;

public record AgentSummary(UUID id, String key, String name, boolean isStandard, String outputKind,
		List<String> outputKinds, UUID currentVersionId) {
}
