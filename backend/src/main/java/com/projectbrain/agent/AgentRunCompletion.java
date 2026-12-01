package com.projectbrain.agent;

import java.util.HashMap;
import java.util.ArrayList;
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
import com.projectbrain.quality.api.AutomatedResults;
import com.projectbrain.quality.api.NewCase;
import com.projectbrain.quality.api.RoundView;
import com.projectbrain.quality.api.Testing;
import com.projectbrain.organization.api.Permission;
import com.projectbrain.project.api.ProjectLookup;
import com.projectbrain.project.api.ProjectStatus;
import com.projectbrain.shared.web.ConflictException;
import com.projectbrain.shared.web.ForbiddenException;
import com.projectbrain.shared.web.NotFoundException;
import com.projectbrain.task.api.TaskContract;
import com.projectbrain.task.api.TaskContractReader;
import com.projectbrain.task.api.TaskRunAccess;
import com.projectbrain.task.api.TaskWriter;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.stereotype.Component;
import tools.jackson.databind.JsonNode;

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

	private final TaskContractReader contracts;

	private final ProjectLookup projects;

	private final TaskWriter taskWriter;

	private final SubmissionValidator validator;

	private final SubmissionChecks checks;

	private final Testing testing;

	AgentRunCompletion(OrgTx orgTx, AgentRunStore runs, TaskRunAccess tasks, RunTokenIssuer tokens,
			AuditLog auditLog, TaskContractReader contracts, ProjectLookup projects, TaskWriter taskWriter,
			SubmissionValidator validator, SubmissionChecks checks, Testing testing) {
		this.testing = testing;
		this.contracts = contracts;
		this.projects = projects;
		this.taskWriter = taskWriter;
		this.validator = validator;
		this.checks = checks;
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
		if ("SUBMITTED".equals(response.status())) {
			submit(run, response);
		}
		else if (UNFINISHED_OUTCOMES.contains(response.status())) {
			end(run, response.status(), response.errorCode(), response.reason(), response.steps(), response.usage());
		}
		else {
			end(run, "FAILED", "INVALID_OUTPUT", null, response.steps(), response.usage());
		}
	}

	/**
	 * Saves the submission and puts the task in review, all or nothing, after checking again that the person who
	 * started the run may still do this. A submission that cannot be accepted fails the run.
	 */
	private void submit(RunRef run, AgentRunResponse response) {
		String failure;
		try {
			orgTx.inOrgAs(run.actor(), run.orgId(), Permission.EDIT_TASKS, () -> {
				runs.lockActive(run.orgId(), run.runId()).ifPresent(active -> accept(run, active, response));
				return null;
			});
			return;
		}
		catch (ForbiddenException | NotFoundException ex) {
			failure = "ACCESS_REVOKED";
		}
		catch (InvalidSubmissionException ex) {
			failure = "INVALID_OUTPUT";
		}
		catch (ArchivedProject ex) {
			failure = "PROJECT_ARCHIVED";
		}
		catch (ConflictException ex) {
			failure = "TASK_CHANGED";
		}
		catch (RuntimeException ex) {
			log.error("Could not save the submission of agent run {}: {}", run.runId(), ex.getClass().getSimpleName());
			failure = "INTERNAL_ERROR";
		}
		end(run, "FAILED", failure, null, response.steps(), response.usage());
	}

	private void accept(RunRef run, ActiveRun active, AgentRunResponse response) {
		AgentRunStore.Target target = runs.target(run.orgId(), run.runId());
		if (projects.requireStatus(run.orgId(), target.projectId()) == ProjectStatus.ARCHIVED) {
			throw new ArchivedProject();
		}
		if (runs.isQa(run.orgId(), run.runId())) {
			acceptTestCases(run, active, response);
			return;
		}
		TaskContract contract = contracts.version(run.orgId(), active.taskId(), target.contractVersion())
			.orElseThrow();
		validator.validate(contract.outputKind(), response.submission());
		response.steps().forEach(step -> runs.insertStep(run.orgId(), run.runId(), step));
		runs.recordUsage(run.orgId(), run.runId(), response.usage());
		runs.insertSubmission(run.orgId(), run.runId(), target.projectId(), active.taskId(), contract,
				response.submission(), checks.run(contract, response.submission()));
		runs.finish(run.orgId(), run.runId(), "SUCCEEDED", null, null);
		// The person who started the run is the submitter, so the approval rules apply to them as usual.
		taskWriter.submitFromAgent(run.orgId(), active.taskId(), run.actor(), run.runId());
		tokens.revokeForRun(run.orgId(), run.runId());
		Spent spent = runs.spent(run.orgId(), run.runId()).orElseThrow();
		auditLog.recordAs(run.actor(), run.orgId(), "AGENT_RUN_SUCCEEDED", "AI_RUN", run.runId(),
				Map.of("runId", run.runId().toString(), "tokens", spent.tokens(), "costUsd", spent.costUsd()));
	}

	/** A QA text run: its test cases go on the open round, and the task stays in testing. */
	private void acceptTestCases(RunRef run, ActiveRun active, AgentRunResponse response) {
		validator.validate("TEST_CASES", response.submission());
		RoundView round = testing.open(run.orgId(), active.taskId())
			.orElseThrow(() -> new ConflictException("The testing round is no longer open."));
		List<NewCase> cases = new ArrayList<>();
		for (JsonNode item : response.submission().path("testCases")) {
			List<String> steps = new ArrayList<>();
			item.path("steps").forEach(step -> steps.add(step.asString()));
			cases.add(new NewCase(item.path("title").asString().strip(), steps.isEmpty() ? null : String.join("\n", steps),
					item.path("expected").asString()));
		}
		response.steps().forEach(step -> runs.insertStep(run.orgId(), run.runId(), step));
		runs.recordUsage(run.orgId(), run.runId(), response.usage());
		testing.recordQaResult(run.orgId(), round.id(), run.runId(), null,
				new AutomatedResults(null, null, null, null, null), cases);
		succeed(run);
	}

	/** Ends a QA run that put its results on the round rather than submitting. */
	void succeedWithoutSubmission(RunRef run) {
		orgTx.inOrgAs(run.actor(), run.orgId(), Permission.EDIT_TASKS, () -> {
			runs.lockActive(run.orgId(), run.runId()).ifPresent(active -> succeed(run));
			return null;
		});
	}

	private void succeed(RunRef run) {
		runs.finish(run.orgId(), run.runId(), "SUCCEEDED", null, null);
		tokens.revokeForRun(run.orgId(), run.runId());
		Spent spent = runs.spent(run.orgId(), run.runId()).orElseThrow();
		auditLog.recordAs(run.actor(), run.orgId(), "AGENT_RUN_SUCCEEDED", "AI_RUN", run.runId(),
				Map.of("runId", run.runId().toString(), "tokens", spent.tokens(), "costUsd", spent.costUsd(), "mode",
						"QA"));
	}

	/**
	 * Saves a finished coding run's pull request summary and puts the task in review, all or nothing, after checking
	 * again that the person who started the run may still do this. Otherwise fails the run. The pull request itself is
	 * checked by its tests and its reviewer, so the written-output checks do not apply.
	 */
	boolean submitCoding(RunRef run, JsonNode content) {
		String failure;
		try {
			orgTx.inOrgAs(run.actor(), run.orgId(), Permission.EDIT_TASKS, () -> {
				runs.lockActive(run.orgId(), run.runId()).ifPresent(active -> {
					AgentRunStore.Target target = runs.target(run.orgId(), run.runId());
					if (projects.requireStatus(run.orgId(), target.projectId()) == ProjectStatus.ARCHIVED) {
						throw new ArchivedProject();
					}
					TaskContract contract = contracts.version(run.orgId(), active.taskId(), target.contractVersion())
						.orElseThrow();
					runs.insertSubmission(run.orgId(), run.runId(), target.projectId(), active.taskId(), contract,
							content, List.of());
					runs.finish(run.orgId(), run.runId(), "SUCCEEDED", null, null);
					taskWriter.submitFromAgent(run.orgId(), active.taskId(), run.actor(), run.runId());
					tokens.revokeForRun(run.orgId(), run.runId());
					Spent spent = runs.spent(run.orgId(), run.runId()).orElseThrow();
					auditLog.recordAs(run.actor(), run.orgId(), "AGENT_RUN_SUCCEEDED", "AI_RUN", run.runId(),
							Map.of("runId", run.runId().toString(), "tokens", spent.tokens(), "costUsd", spent.costUsd()));
				});
				return null;
			});
			return true;
		}
		catch (ForbiddenException | NotFoundException ex) {
			failure = "ACCESS_REVOKED";
		}
		catch (ArchivedProject ex) {
			failure = "PROJECT_ARCHIVED";
		}
		catch (ConflictException ex) {
			failure = "TASK_CHANGED";
		}
		catch (RuntimeException ex) {
			log.error("Could not save the submission of coding run {}: {}", run.runId(), ex.getClass().getSimpleName());
			failure = "INTERNAL_ERROR";
		}
		end(run, "FAILED", failure, null, List.of(), null);
		return false;
	}

	/** Ends a run that did not submit, such as a coding run past its caps, and gives its task back. */
	void endUnfinished(RunRef run, String status, String code, String reason) {
		end(run, status, code, reason, List.of(), null);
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

	/** Rolls the submission back. */
	private static final class ArchivedProject extends RuntimeException {
	}

	/** actor is the person who started the run. */
	record RunRef(UUID runId, UUID orgId, UUID actor) {
	}

}
