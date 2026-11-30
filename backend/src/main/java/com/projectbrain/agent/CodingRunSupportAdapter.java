package com.projectbrain.agent;

import java.time.Instant;
import java.util.HashSet;
import java.util.List;
import java.util.UUID;

import com.projectbrain.agent.AgentAiClient.Step;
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

	private final OrgTx orgTx;

	private final AgentRunStore runs;

	private final AgentStore agents;

	private final TaskContractReader contracts;

	private final TaskRunAccess tasks;

	private final ProjectLookup projects;

	private final RunTokenIssuer tokens;

	private final AgentRunWorker worker;

	private final AgentRunCompletion completion;

	CodingRunSupportAdapter(OrgTx orgTx, AgentRunStore runs, AgentStore agents, TaskContractReader contracts,
			TaskRunAccess tasks, ProjectLookup projects, RunTokenIssuer tokens, AgentRunWorker worker,
			AgentRunCompletion completion) {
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
	public void end(UUID orgId, UUID runId, UUID actor, String status, String errorCode) {
		completion.endUnfinished(new RunRef(runId, orgId, actor), status, errorCode, null);
	}

	private AgentVersion version(UUID orgId, UUID runId) {
		return agents.version(orgId, runs.agentVersionId(orgId, runId)).orElseThrow();
	}

}
