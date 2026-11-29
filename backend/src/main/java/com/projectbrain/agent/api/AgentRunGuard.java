package com.projectbrain.agent.api;

import java.util.UUID;

public interface AgentRunGuard {

	/** True while an agent run on this task is queued or running. Must run inside an organization transaction. */
	boolean hasActiveRun(UUID orgId, UUID taskId);

}
