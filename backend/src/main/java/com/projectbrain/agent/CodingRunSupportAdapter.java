package com.projectbrain.agent;

import java.time.Instant;
import java.util.HashSet;
import java.util.List;
import java.util.UUID;

import com.projectbrain.agent.AgentAiClient.Step;
import com.projectbrain.agent.AgentAiClient.Usage;
import com.projectbrain.agent.AgentRunStore.TokenTotals;
import com.projectbrain.agent.api.SpendGuard;
import com.projectbrain.shared.web.ConflictException;
import tools.jackson.databind.JsonNode;
import tools.jackson.databind.node.ObjectNode;
import com.projectbrain.agent.AgentRunCompletion.RunRef;
import com.projectbrain.agent.api.AgentVersion;
import com.projectbrain.agent.api.CodingRunSupport;
import com.projectbrain.identity.api.RunTokenIssuer;
import com.projectbrain.organization.api.OrgTx;
import com.projectbrain.organization.api.Permission;
import com.projectbrain.project.api.ProjectLookup;
import com.projectbrain.project.api.ProjectStatus;
import com.projectbrain.task.api.TaskContract;
import com.projectbrain.task.api.TaskContractReader;
import com.projectbrain.task.api.TaskRunAccess;
import org.springframework.stereotype.Component;

@Component
class CodingRunSupportAdapter implements CodingRunSupport {

	/** The token outlives the run's time cap by a minute. */
	private static final int TOKEN_GRACE_SECONDS = 60;

	private static final String RELAY_PROMPT_VERSION = "worker-relay-1";

	private final OrgTx orgTx;

	private final AgentRunStore runs;

	private final AgentStore agents;

	private final TaskContractReader contracts;

	private final TaskRunAccess tasks;

	private final ProjectLookup projects;

	private final RunTokenIssuer tokens;

	private final AgentRunWorker worker;

	private final AgentRunCompletion completion;

	private final AgentAiClient ai;

	private final SpendGuard spend;

	CodingRunSupportAdapter(OrgTx orgTx, AgentRunStore runs, AgentStore agents, TaskContractReader contracts,
			TaskRunAccess tasks, ProjectLookup projects, RunTokenIssuer tokens, AgentRunWorker worker,
			AgentRunCompletion completion, AgentAiClient ai, SpendGuard spend) {
		this.ai = ai;
		this.spend = spend;
		this.orgTx = orgTx;
		this.runs = runs;
		this.agents = agents;
		this.contracts = contracts;
		this.tasks = tasks;
		this.projects = projects;
		this.tokens = tokens;
		this.worker = worker;
		this.completion = completion;
	}

	@Override
	public Brief start(UUID orgId, UUID runId, UUID actor, int maxSteps, int timeSeconds) {
		return orgTx.inOrgAs(actor, orgId, Permission.EDIT_TASKS, () -> {
			AgentRunStore.Target target = runs.target(orgId, runId);
			if (projects.requireStatus(orgId, target.projectId()) == ProjectStatus.ARCHIVED) {
				throw new IllegalStateException("Project archived");
			}
			if (!runs.markRunning(orgId, runId)) {
				throw new IllegalStateException("Run is no longer queued");
			}
			runs.touch(orgId, runId);
			UUID taskId = runs.lockActive(orgId, runId).orElseThrow().taskId();
			AgentVersion version = agents.version(orgId, runs.agentVersionId(orgId, runId)).orElseThrow();
			TaskContract contract = contracts.version(orgId, taskId, target.contractVersion()).orElseThrow();
			List<String> comments = tasks.rejectionComments(orgId, taskId);
			String token = tokens.issue(orgId, actor, runId, new HashSet<>(version.allowedTools()),
					Instant.now().plusSeconds(timeSeconds + TOKEN_GRACE_SECONDS));
			return new Brief(target.projectId(), taskId, version.provider(), version.model(), version.rolePrompt(),
					version.playbook(), version.allowedTools(), contract.goal(), contract.acceptanceCriteria(),
					contract.inputs(),
					comments.subList(Math.max(0, comments.size() - AgentRunWorker.MAX_COMMENTS), comments.size()),
					worker.tokenCap(orgId, version), Math.min(maxSteps, version.maxSteps()), token);
		});
	}

	@Override
	public StepResult recordStep(UUID orgId, UUID runId, UUID actor, int maxSteps, WorkerStep step) {
		StepResult result = orgTx.withOrgContext(actor, orgId, () -> {
			if (runs.lockActive(orgId, runId).isEmpty()) {
				return StepResult.RUN_ENDED;
			}
			if (step.step() > Math.min(maxSteps, version(orgId, runId).maxSteps())) {
				return StepResult.OVER_CAP;
			}
			runs.insertStep(orgId, runId, new Step(step.step(), step.kind(), step.toolName(), null, step.inputTokens(),
					step.outputTokens(), step.durationMs(), step.outcome(), step.summary(), step.link()));
			runs.touch(orgId, runId);
			return StepResult.SAVED;
		});
		if (result == StepResult.OVER_CAP) {
			completion.endUnfinished(new RunRef(runId, orgId, actor), "LIMIT_REACHED", "STEP_CAP", null);
		}
		return result;
	}

	@Override
	public ModelRelay relayModel(UUID orgId, UUID runId, UUID actor, JsonNode call) {
		record Prepared(AgentVersion version, String refusal) {
		}
		Prepared prepared = orgTx.withOrgContext(actor, orgId, () -> {
			if (runs.lockActive(orgId, runId).isEmpty() || !runs.isRunning(orgId, runId)) {
				return null;
			}
			AgentVersion version = version(orgId, runId);
			try {
				spend.requireAvailable(orgId);
			}
			catch (ConflictException ex) {
				return new Prepared(version, "BUDGET");
			}
			TokenTotals used = runs.tokens(orgId, runId);
			long spent = (long) used.input() + used.output();
			// What is left for the run: its own limit, and what this month's budget still allows.
			long cap = Math.min(worker.agentCap(version), spent + spend.tokensLeft(orgId));
			long estimate = call.path("messages").toString().length() / 4 + call.path("maxOutputTokens").asLong(0);
			return new Prepared(version, spent + estimate > cap ? "TOKEN_CAP" : null);
		});
		if (prepared == null) {
			return new ModelRelay(ModelRelay.Outcome.RUN_ENDED, null, null);
		}
		if (prepared.refusal() != null) {
			return new ModelRelay(ModelRelay.Outcome.REFUSED, null, prepared.refusal());
		}
		ObjectNode request = ((ObjectNode) call.deepCopy());
		request.put("provider", prepared.version().provider());
		request.put("model", prepared.version().model());
		try {
			JsonNode reply = ai.modelCall(request);
			JsonNode usage = reply.path("usage");
			record(orgId, runId, actor, prepared.version(), usage.path("inputTokens").asInt(0),
					usage.path("outputTokens").asInt(0));
			return new ModelRelay(ModelRelay.Outcome.OK, reply, null);
		}
		catch (AgentAiException ex) {
			if (ex.usage() != null) {
				record(orgId, runId, actor, prepared.version(), ex.usage().inputTokens(), ex.usage().outputTokens());
			}
			return new ModelRelay(ModelRelay.Outcome.FAILED, null, ex.code());
		}
	}

	/** Adds one call's tokens to the run's totals and prices them, whether or not the run is still active. */
	private void record(UUID orgId, UUID runId, UUID actor, AgentVersion version, int input, int output) {
		orgTx.withOrgContext(actor, orgId, () -> {
			TokenTotals used = runs.tokens(orgId, runId);
			runs.recordUsage(orgId, runId, new Usage(version.provider(), version.model(), RELAY_PROMPT_VERSION,
					used.input() + Math.max(0, input), used.output() + Math.max(0, output)));
			return null;
		});
	}

	@Override
	public boolean heartbeat(UUID orgId, UUID runId, UUID actor) {
		return orgTx.withOrgContext(actor, orgId, () -> {
			if (runs.lockActive(orgId, runId).isEmpty()) {
				return false;
			}
			runs.touch(orgId, runId);
			return true;
		});
	}

	@Override
	public void end(UUID orgId, UUID runId, UUID actor, String status, String errorCode, String reason) {
		completion.endUnfinished(new RunRef(runId, orgId, actor), status, errorCode, reason);
	}

	@Override
	public void succeedWithoutSubmission(UUID orgId, UUID runId, UUID actor) {
		completion.succeedWithoutSubmission(new RunRef(runId, orgId, actor));
	}

	@Override
	public boolean submit(UUID orgId, UUID runId, UUID actor, JsonNode content) {
		return completion.submitCoding(new RunRef(runId, orgId, actor), content);
	}

	@Override
	public java.util.Optional<ActiveRun> activeRun(UUID orgId, UUID taskId) {
		return runs.activeForTask(orgId, taskId);
	}

	@Override
	public java.util.Optional<UUID> lastRequester(UUID orgId, UUID taskId) {
		return runs.lastRequester(orgId, taskId);
	}

	@Override
	public void attachWorker(UUID orgId, UUID runId, UUID actor, String handle) {
		orgTx.withOrgContext(actor, orgId, () -> {
			runs.attachWorker(orgId, runId, handle);
			return null;
		});
	}

	private AgentVersion version(UUID orgId, UUID runId) {
		return agents.version(orgId, runs.agentVersionId(orgId, runId)).orElseThrow();
	}

}
