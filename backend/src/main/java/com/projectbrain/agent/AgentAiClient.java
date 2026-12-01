package com.projectbrain.agent;

import java.util.List;
import java.util.UUID;
import java.util.function.Consumer;

import com.projectbrain.task.api.ContractInputs;
import tools.jackson.databind.JsonNode;

/** Private connection to the agent routes of the stateless Python AI service. */
public interface AgentAiClient {

	/** Gives each step to the consumer as it arrives, and returns the final result. */
	AgentRunResponse run(AgentRunRequest request, Consumer<AgentStepEvent> onStep);

	ContractDraft draftContract(DraftRequest request);

	/**
	 * One model call for a coding worker: the request names provider, model, messages, tools and maxOutputTokens. Returns
	 * the reply with its usage. Throws AgentAiException with a safe code, and usage when known.
	 */
	default JsonNode modelCall(JsonNode request) {
		throw new AgentAiException("SERVICE_UNAVAILABLE");
	}

	/** One model call that rewrites a release's draft notes. */
	default ReleaseNotes releaseNotes(ReleaseNotesRequest request) {
		throw new AgentAiException("SERVICE_UNAVAILABLE");
	}

	record ReleaseNotesRequest(String provider, String model, String releaseName, String draft,
			List<ReleaseNoteItem> items) {

		/** Leaves out the project text, so it cannot reach a log. */
		@Override
		public String toString() {
			return "ReleaseNotesRequest[provider=" + provider + ", model=" + model + "]";
		}

	}

	record ReleaseNoteItem(String title, String summary) {
	}

	record ReleaseNotes(String notes, Usage usage) {
	}

	record AgentRunRequest(UUID runId, UUID projectId, String provider, String model, String rolePrompt,
			String playbook, List<String> allowedTools, String outputKind, Contract contract,
			List<String> rejectionComments, long tokenCap, int stepCap, int timeCapSeconds, String mcpUrl,
			String mcpToken) {

		/** Leaves out the token and the prompts, so neither can reach a log. */
		@Override
		public String toString() {
			return "AgentRunRequest[runId=" + runId + "]";
		}

	}

	record Contract(String goal, List<String> acceptanceCriteria, ContractInputs inputs) {
	}

	record Usage(String provider, String model, String promptVersion, int inputTokens, int outputTokens) {
	}

	/** summary and link are set only by coding workers: a fact-based line such as "wrote src/a.ts" and a GitHub link. */
	record Step(int step, String kind, String toolName, String argumentSummary, int inputTokens, int outputTokens,
			int durationMs, String outcome, String summary, String link) {

		public Step(int step, String kind, String toolName, String argumentSummary, int inputTokens, int outputTokens,
				int durationMs, String outcome) {
			this(step, kind, toolName, argumentSummary, inputTokens, outputTokens, durationMs, outcome, null, null);
		}

	}

	/** usage holds the run's totals so far. */
	record AgentStepEvent(Step step, Usage usage) {
	}

	record AgentRunResponse(String status, String errorCode, String reason, JsonNode submission, List<Step> steps,
			Usage usage) {
	}

	record DraftRequest(String provider, String model, DraftTask task, String jobRole, List<String> outputKinds,
			List<DraftStory> stories) {
	}

	record DraftTask(String title, String description) {
	}

	record DraftStory(String title, List<String> acceptanceCriteria) {
	}

	record ContractDraft(String goal, List<String> acceptanceCriteria, String outputKind, List<String> searches,
			Usage usage) {
	}

}
