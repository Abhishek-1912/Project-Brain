package com.projectbrain.agent.api;

import java.util.List;
import java.util.UUID;

import com.projectbrain.task.api.ContractInputs;

/** What a coding worker needs from an agent run. Each method opens its own transaction. */
public interface CodingRunSupport {

	/** Everything the worker needs. runToken is the run's MCP token, shown only here. */
	record Brief(UUID projectId, UUID taskId, String provider, String model, String rolePrompt, String playbook,
			List<String> allowedTools, String goal, List<String> acceptanceCriteria, ContractInputs inputs,
			List<String> rejectionComments, long tokenCap, int maxSteps, String runToken) {

		@Override
		public String toString() {
			return "Brief[taskId=" + taskId + "]";
		}

	}

	record WorkerStep(int step, String kind, String toolName, String summary, String link, int inputTokens,
			int outputTokens, int durationMs, String outcome) {
	}

	enum StepResult {
		SAVED, OVER_CAP, RUN_ENDED
	}

	/**
	 * Starts a queued run for its worker, after checking again that the person who pressed Run may still edit the
	 * task, and makes the run's token. Throws IllegalStateException if the run cannot start.
	 */
	Brief start(UUID orgId, UUID runId, UUID actor, int maxSteps, int timeSeconds);

	/** A step past maxSteps ends the run with LIMIT_REACHED. */
	StepResult recordStep(UUID orgId, UUID runId, UUID actor, int maxSteps, WorkerStep step);

	/** False once the run has ended. */
	boolean heartbeat(UUID orgId, UUID runId, UUID actor);

	/** Ends an active run that did not submit, gives its task back and revokes its token. */
	void end(UUID orgId, UUID runId, UUID actor, String status, String errorCode);

}
