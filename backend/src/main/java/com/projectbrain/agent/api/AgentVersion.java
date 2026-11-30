package com.projectbrain.agent.api;

import java.math.BigDecimal;
import java.time.OffsetDateTime;
import java.util.List;
import java.util.UUID;

/** One saved setup of an agent. It never changes, so a run can always show what it used. */
public record AgentVersion(UUID id, UUID agentId, int version, String rolePrompt, String playbook,
		List<String> allowedTools, String provider, String model, int maxTokensPerRun, BigDecimal maxCostUsdPerRun,
		int maxSteps, String outputKind, List<String> outputKinds, UUID createdBy, OffsetDateTime createdAt) {
}
