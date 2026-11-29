package com.projectbrain.agent;

import java.util.HashMap;
import java.util.List;
import java.util.Map;
import java.util.Set;
import java.util.UUID;
import java.util.regex.Pattern;

import com.projectbrain.agent.AgentAiClient.AgentRunResponse;
import com.projectbrain.agent.AgentAiClient.AgentStepEvent;
import com.projectbrain.agent.AgentAiClient.Step;
import com.projectbrain.agent.AgentAiClient.Usage;
import com.projectbrain.agent.AgentRunStore.ActiveRun;
import com.projectbrain.agent.AgentRunStore.Spent;
import com.projectbrain.audit.api.AuditLog;
import com.projectbrain.identity.api.RunTokenIssuer;
import com.projectbrain.organization.api.OrgTx;
import com.projectbrain.task.api.TaskRunAccess;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.stereotype.Component;

/**
 * Records what a run does and how it ends. It records even after the person who started the run has lost access,
 * because what was spent stays spent. A run that has already finished is never changed.
 */
@Component
class AgentRunCompletion {

	private static final Logger log = LoggerFactory.getLogger(AgentRunCompletion.class);

	private static final Set<String> UNFINISHED_OUTCOMES = Set.of("FAILED", "NEEDS_INPUT", "LIMIT_REACHED");

	private static final Pattern SAFE_CODE = Pattern.compile("[A-Z_]{1,40}");

	private static final long[] RETRY_MILLIS = { 250, 1000, 3000 };

	private final OrgTx orgTx;

	private final AgentRunStore runs;

	private final TaskRunAccess tasks;

	private final RunTokenIssuer tokens;

	private final AuditLog auditLog;

	AgentRunCompletion(OrgTx orgTx, AgentRunStore runs, TaskRunAccess tasks, RunTokenIssuer tokens,
			AuditLog auditLog) {
		this.orgTx = orgTx;
		this.runs = runs;
		this.tasks = tasks;
		this.tokens = tokens;
		this.auditLog = auditLog;
	}

	/** Saves one step and the totals so far, so spending is visible and counted while the run goes on. */
	void recordStep(RunRef run, AgentStepEvent event) {
		orgTx.withOrgContext(run.actor(), run.orgId(), () -> {
			if (runs.lockActive(run.orgId(), run.runId()).isPresent()) {
				runs.insertStep(run.orgId(), run.runId(), event.step());
				runs.recordUsage(run.orgId(), run.runId(), event.usage());
			}
			return null;
		});
	}

	void complete(RunRef run, AgentRunResponse response) {
		if (!UNFINISHED_OUTCOMES.contains(response.status())) {
			// Submissions are accepted from Task 9.
			end(run, "FAILED", "INVALID_OUTPUT", null, response.steps(), response.usage());
			return;
		}
		end(run, response.status(), response.errorCode(), response.reason(), response.steps(), response.usage());
	}

	void fail(RunRef run, String code, Usage usage) {
		end(run, "FAILED", code, null, List.of(), usage);
	}

	/** Retries, because a run left active blocks its task until the next restart. */
	private void end(RunRef run, String status, String errorCode, String reason, List<Step> steps, Usage usage) {
		for (int attempt = 0; attempt <= RETRY_MILLIS.length; attempt++) {
			try {
				orgTx.withOrgContext(run.actor(), run.orgId(), () -> {
					runs.lockActive(run.orgId(), run.runId()).ifPresent(active -> {
						steps.forEach(step -> runs.insertStep(run.orgId(), run.runId(), step));
						if (usage != null) {
							runs.recordUsage(run.orgId(), run.runId(), usage);
						}
						String code = errorCode == null || SAFE_CODE.matcher(errorCode).matches() ? errorCode
								: "INTERNAL_ERROR";
						runs.finish(run.orgId(), run.runId(), status, code, reason);
						release(run, active, status, code);
					});
					return null;
				});
				return;
			}
			catch (RuntimeException ex) {
				log.error("Could not finish agent run {}: {}", run.runId(), ex.getClass().getSimpleName());
				if (attempt == RETRY_MILLIS.length || !pause(RETRY_MILLIS[attempt])) {
					return;
				}
			}
		}
	}

	/**
	 * Gives the task back, revokes the token and records the end. Must run inside a transaction with the context of the
	 * person who started the run.
	 */
	void release(RunRef run, ActiveRun active, String status, String errorCode) {
		tasks.find(run.orgId(), active.taskId())
			.filter(task -> "IN_PROGRESS".equals(task.status()))
			.ifPresent(task -> tasks.setStatus(run.orgId(), task.id(), active.previousTaskStatus()));
		tokens.revokeForRun(run.orgId(), run.runId());
		Spent spent = runs.spent(run.orgId(), run.runId()).orElseThrow();
		Map<String, Object> metadata = new HashMap<>();
		metadata.put("status", status);
		if (errorCode != null) {
			metadata.put("errorCode", errorCode);
		}
		metadata.put("tokens", spent.tokens());
		metadata.put("costUsd", spent.costUsd());
		auditLog.recordAs(run.actor(), run.orgId(), "AGENT_RUN_FAILED", "AI_RUN", run.runId(), metadata);
	}

	private static boolean pause(long millis) {
		try {
			Thread.sleep(millis);
			return true;
		}
		catch (InterruptedException ex) {
			Thread.currentThread().interrupt();
			return false;
		}
	}

	/** actor is the person who started the run. */
	record RunRef(UUID runId, UUID orgId, UUID actor) {
	}

}
