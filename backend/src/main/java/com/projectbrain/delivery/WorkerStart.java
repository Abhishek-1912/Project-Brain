package com.projectbrain.delivery;

import java.util.UUID;

/** What a runner needs to start one worker. The ticket is the only secret, and it is never printed. */
record WorkerStart(UUID runId, String ticket, String backendUrl, WorkerLimits limits) {

	@Override
	public String toString() {
		return "WorkerStart[runId=" + runId + "]";
	}

}
