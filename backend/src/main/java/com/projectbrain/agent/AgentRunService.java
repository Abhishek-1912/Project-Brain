package com.projectbrain.agent;

import java.util.List;
import java.util.Map;
import java.util.UUID;
import java.util.Optional;

import com.projectbrain.agent.AgentRunStore.NewRun;
import com.projectbrain.agent.AgentRunStore.RunView;
import com.projectbrain.agent.api.AgentDefinition;
import com.projectbrain.agent.api.AgentVersion;
import com.projectbrain.agent.api.ModelPricing;
import com.projectbrain.agent.api.SpendGuard;
import com.projectbrain.agent.AgentRunCompletion.RunRef;
import com.projectbrain.delivery.api.CodingRuns;
import com.projectbrain.delivery.api.CodingRuns.Reservation;
import com.projectbrain.audit.api.AuditLog;
import com.projectbrain.identity.api.CurrentUserProvider;
import com.projectbrain.organization.api.OrgTx;
import com.projectbrain.quality.api.Testing;
import com.projectbrain.organization.api.Permission;
import com.projectbrain.project.api.ProjectLookup;
import com.projectbrain.project.api.ProjectStatus;
import com.projectbrain.shared.web.ConflictException;
import com.projectbrain.shared.web.NotFoundException;
import com.projectbrain.shared.web.ServiceUnavailableException;
import com.projectbrain.shared.web.UnprocessableException;
import com.projectbrain.task.api.TaskContract;
import com.projectbrain.task.api.TaskContractReader;
import com.projectbrain.task.api.TaskRunAccess;
import com.projectbrain.task.api.TaskRunAccess.RunnableTask;
import com.projectbrain.plans.api.PlanLimits;
import com.projectbrain.plans.api.PlanLimits.Limit;
import org.springframework.stereotype.Service;

/** A person starts each run. Nothing starts one by itself. */
@Service
class AgentRunService {

	private static final List<String> RUNNABLE = List.of("BACKLOG", "TODO", "IN_PROGRESS");

	private final OrgTx orgTx;

	private final AgentRunStore runs;

	private final AgentStore agents;

	private final TaskRunAccess tasks;

	private final TaskContractReader contracts;

	private final ProjectLookup projects;

	private final SpendGuard spend;

	private final CurrentUserProvider currentUser;

	private final AuditLog auditLog;

	private final AgentRunWorker worker;

	private final ModelPricing models;

	private final CodingRuns coding;

	private final AgentRunCompletion completion;

	private final Testing testing;

	private final PlanLimits limits;

	AgentRunService(OrgTx orgTx, AgentRunStore runs, AgentStore agents, TaskRunAccess tasks,
			TaskContractReader contracts, ProjectLookup projects, SpendGuard spend, CurrentUserProvider currentUser,
			AuditLog auditLog, AgentRunWorker worker, ModelPricing models, CodingRuns coding,
			AgentRunCompletion completion, Testing testing, PlanLimits limits) {
		this.limits = limits;
		this.testing = testing;
		this.coding = coding;
		this.completion = completion;
		this.models = models;
		this.orgTx = orgTx;
		this.runs = runs;
		this.agents = agents;
		this.tasks = tasks;
		this.contracts = contracts;
		this.projects = projects;
		this.spend = spend;
		this.currentUser = currentUser;
		this.auditLog = auditLog;
		this.worker = worker;
	}

	RunView start(UUID orgId, UUID taskId, UUID agentId) {
		UUID actor = currentUser.get().id();
		UUID runId = UUID.randomUUID();
		// A pull request run checks its repository and holds a worker slot first, outside the run's transaction.
		Optional<Reservation> reservation = coding.reserve(orgId, taskId, runId);
		AgentRunWorker.Job job;
		try {
			job = save(orgId, taskId, agentId, actor, runId, reservation.isPresent());
		}
		catch (RuntimeException ex) {
			reservation.ifPresent(coding::cancel);
			throw ex;
		}
		// Read before the worker can finish the run, so the answer describes the run as accepted.
		RunView accepted = get(orgId, runId);
		if (reservation.isPresent()) {
			coding.launch(reservation.get(), actor);
		}
		else if (!worker.submit(job)) {
			throw new ServiceUnavailableException("Too many agent runs are waiting. Try again shortly.");
		}
		return accepted;
	}

	/**
	 * Runs the organization's QA agent on a task in testing. With an open pull request it works in the worker on the
	 * same branch; otherwise it writes test cases as text. The task's status is left alone.
	 */
	RunView startQa(UUID orgId, UUID taskId) {
		UUID actor = currentUser.get().id();
		UUID runId = UUID.randomUUID();
		Optional<Reservation> reservation = coding.reserveQa(orgId, taskId, runId);
		AgentRunWorker.Job job;
		try {
			job = saveQa(orgId, taskId, actor, runId, reservation.isPresent());
		}
		catch (RuntimeException ex) {
			reservation.ifPresent(coding::cancel);
			throw ex;
		}
		RunView accepted = get(orgId, runId);
		if (reservation.isPresent()) {
			coding.launch(reservation.get(), actor);
		}
		else if (!worker.submit(job)) {
			throw new ServiceUnavailableException("Too many agent runs are waiting. Try again shortly.");
		}
		return accepted;
	}

	private AgentRunWorker.Job saveQa(UUID orgId, UUID taskId, UUID actor, UUID runId, boolean code) {
		return orgTx.inOrg(orgId, Permission.EDIT_TASKS, () -> {
			RunnableTask task = tasks.lock(orgId, taskId).orElseThrow(() -> new NotFoundException("Task not found."));
			if (projects.requireStatus(orgId, task.projectId()) == ProjectStatus.ARCHIVED) {
				throw new ConflictException("The project is archived.");
			}
			if (!"IN_TESTING".equals(task.status())) {
				throw new ConflictException("Only a task in testing can be tested by the QA agent.");
			}
			UUID round = testing.open(orgId, taskId)
				.orElseThrow(() -> new ConflictException("Only a task in testing can be tested by the QA agent."))
				.id();
			if (runs.hasActiveRun(orgId, taskId)) {
				throw new ConflictException("An agent is already working on this task.");
			}
			AgentDefinition agent = agents.activeByKey(orgId, "QA")
				.orElseThrow(() -> new UnprocessableException("Add an active QA agent first."));
			AgentVersion version = agents.version(orgId, agent.currentVersionId()).orElseThrow();
			if (models.find(version.provider(), version.model()).isEmpty()) {
				throw new UnprocessableException(
						"This agent's model is no longer available. Edit the agent to choose one.");
			}
			String kind = code ? "CODE_CHANGE" : "TEST_CASES";
			if (!version.outputKinds().contains(kind)) {
				throw new UnprocessableException("The QA agent cannot produce " + kind + ". Edit the agent to add it.");
			}
			TaskContract contract = contracts.current(orgId, taskId)
				.orElseThrow(() -> new ConflictException("Add a contract first."));
			limits.require(orgId, Limit.AGENT_RUNS);
			if (code) {
				limits.require(orgId, Limit.CODING_RUNS);
			}
			spend.requireAvailable(orgId);
			runs.insert(new NewRun(runId, orgId, task.projectId(), actor, taskId, version.id(), contract.version(),
					"IN_TESTING", version.provider(), version.model()));
			runs.setMode(orgId, runId, "QA");
			testing.linkQaRun(orgId, round, runId);
			auditLog.record(orgId, "AGENT_RUN_STARTED", "AI_RUN", runId,
					Map.of("taskId", taskId.toString(), "agentId", agent.id().toString(), "agentVersion",
							version.version(), "contractVersion", contract.version(), "mode", "QA"));
			return new AgentRunWorker.Job(runId, orgId, task.projectId(), taskId, actor, version.id(),
					contract.version());
		});
	}

	/** Ends a running coding agent at once. Its commits stay on the branch. */
	void stop(UUID orgId, UUID runId) {
		UUID actor = currentUser.get().id();
		RunRef ref = orgTx.inOrg(orgId, Permission.EDIT_TASKS, () -> {
			RunView run = runs.find(orgId, runId).orElseThrow(() -> new NotFoundException("Agent run not found."));
			if (runs.lockActive(orgId, runId).isEmpty() || !coding.isCodingRun(orgId, runId)) {
				throw new ConflictException("Only a running coding agent can be stopped.");
			}
			auditLog.record(orgId, "AGENT_RUN_STOPPED", "AI_RUN", runId, Map.of("taskId", run.taskId().toString()));
			return new RunRef(runId, orgId, runs.lockActive(orgId, runId).orElseThrow().requestedBy());
		});
		completion.endUnfinished(ref, "FAILED", "STOPPED", null);
		coding.stopWorker(orgId, runId);
	}

	/** The worker starts only after this transaction commits, so it can always see the run. */
	private AgentRunWorker.Job save(UUID orgId, UUID taskId, UUID agentId, UUID actor, UUID runId, boolean code) {
		return orgTx.inOrg(orgId, Permission.EDIT_TASKS, () -> {
			// Holding the task makes a second start wait, then see this run.
			RunnableTask task = tasks.lock(orgId, taskId)
				.orElseThrow(() -> new NotFoundException("Task not found."));
			if (projects.requireStatus(orgId, task.projectId()) == ProjectStatus.ARCHIVED) {
				throw new ConflictException("The project is archived.");
			}
			if (runs.hasActiveRun(orgId, taskId)) {
				throw new ConflictException("An agent is already working on this task.");
			}
			List<String> waiting = tasks.unfinishedPrerequisites(orgId, taskId);
			if (!waiting.isEmpty()) {
				throw new ConflictException("This task waits for \"" + waiting.get(0) + "\""
						+ (waiting.size() > 1 ? " and " + (waiting.size() - 1) + " more" : "") + ". Finish that first.");
			}
			if (!RUNNABLE.contains(task.status())) {
				throw new ConflictException("Only a task in Backlog, Todo or In progress can be run.");
			}
			if (task.jobRoleId() == null) {
				throw new ConflictException("Set a responsible job role first.");
			}
			TaskContract contract = contracts.current(orgId, taskId)
				.orElseThrow(() -> new ConflictException("Add a contract first."));
			AgentVersion version = version(orgId, agentId, task.jobRoleId(), contract);
			limits.require(orgId, Limit.AGENT_RUNS);
			if (code) {
				limits.require(orgId, Limit.CODING_RUNS);
			}
			spend.requireAvailable(orgId);
			runs.insert(new NewRun(runId, orgId, task.projectId(), actor, taskId, version.id(), contract.version(),
					task.status(), version.provider(), version.model()));
			tasks.setStatus(orgId, taskId, "IN_PROGRESS");
			auditLog.record(orgId, "AGENT_RUN_STARTED", "AI_RUN", runId,
					Map.of("taskId", taskId.toString(), "agentId", agentId.toString(), "agentVersion",
							version.version(), "contractVersion", contract.version()));
			return new AgentRunWorker.Job(runId, orgId, task.projectId(), taskId, actor, version.id(),
					contract.version());
		});
	}

	List<RunView> forTask(UUID orgId, UUID taskId) {
		return orgTx.inOrg(orgId, Permission.VIEW, () -> {
			tasks.find(orgId, taskId).orElseThrow(() -> new NotFoundException("Task not found."));
			return runs.forTask(orgId, taskId);
		});
	}

	RunView get(UUID orgId, UUID runId) {
		return orgTx.inOrg(orgId, Permission.VIEW,
				() -> runs.find(orgId, runId).orElseThrow(() -> new NotFoundException("Agent run not found.")));
	}

	/** The agent's current setup, if it may take this task. */
	private AgentVersion version(UUID orgId, UUID agentId, UUID jobRoleId, TaskContract contract) {
		AgentDefinition agent = agents.find(orgId, agentId)
			.filter(AgentDefinition::active)
			.filter(candidate -> candidate.approverJobRoleId().equals(jobRoleId))
			.orElseThrow(() -> new UnprocessableException("Choose an active agent for this task's job role."));
		AgentVersion version = agents.version(orgId, agent.currentVersionId()).orElseThrow();
		// Without a listed price the cost limit could not be applied and the run would be recorded as free.
		if (models.find(version.provider(), version.model()).isEmpty()) {
			throw new UnprocessableException(
					"This agent's model is no longer available. Edit the agent to choose one.");
		}
		if (!version.outputKinds().contains(contract.outputKind())) {
			throw new UnprocessableException("The contract asks for " + contract.outputKind()
					+ ", but this agent produces " + String.join(", ", version.outputKinds()) + ".");
		}
		return version;
	}

}
