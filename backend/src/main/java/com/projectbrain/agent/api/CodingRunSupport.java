package com.projectbrain.agent.api;

import java.util.List;
import java.util.UUID;

import com.projectbrain.task.api.ContractInputs;
import tools.jackson.databind.JsonNode;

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

	/** OK carries the reply; REFUSED and FAILED carry a safe code; RUN_ENDED means the run is over. */
	record ModelRelay(Outcome outcome, JsonNode reply, String code) {

		public enum Outcome {
			OK, REFUSED, FAILED, RUN_ENDED
		}

	}

	/**
	 * One model call for the run's worker. Refused before calling the model if it could pass the run's token cap or
	 * the budget is used up. The tokens it used are recorded on the run before the reply is returned, even on failure.
	 */
	ModelRelay relayModel(UUID orgId, UUID runId, UUID actor, JsonNode call);

	/** False once the run has ended. */
	boolean heartbeat(UUID orgId, UUID runId, UUID actor);

	/** Ends an active run that did not submit, gives its task back and revokes its token. */
	default void end(UUID orgId, UUID runId, UUID actor, String status, String errorCode) {
		end(orgId, runId, actor, status, errorCode, null);
	}

	void end(UUID orgId, UUID runId, UUID actor, String status, String errorCode, String reason);

	/** Ends a QA run whose results went on its testing round: SUCCEEDED, no submission, task unchanged. */
	void succeedWithoutSubmission(UUID orgId, UUID runId, UUID actor);

	/** Saves a finished coding run's submission and puts its task in review. False if the run had to fail instead. */
	boolean submit(UUID orgId, UUID runId, UUID actor, JsonNode content);

	record ActiveRun(UUID runId, UUID requestedBy) {
	}

	/** The task's active agent run, if any. Must run inside an organization transaction. */
	java.util.Optional<ActiveRun> activeRun(UUID orgId, UUID taskId);

	/** The person who started the task's newest agent run. Must run inside an organization transaction. */
	java.util.Optional<UUID> lastRequester(UUID orgId, UUID taskId);

	/** Notes the worker that runs this run, so it can be stopped later. */
	void attachWorker(UUID orgId, UUID runId, UUID actor, String handle);

}
