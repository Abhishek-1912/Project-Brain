package com.projectbrain.agent;

import java.math.BigDecimal;
import java.math.RoundingMode;
import java.time.Instant;
import java.time.temporal.ChronoUnit;
import java.util.HashSet;
import java.util.List;
import java.util.UUID;

import com.projectbrain.agent.AgentAiClient.AgentRunRequest;
import com.projectbrain.agent.AgentAiClient.AgentRunResponse;
import com.projectbrain.agent.AgentAiClient.Contract;
import com.projectbrain.agent.AgentRunCompletion.RunRef;
import com.projectbrain.agent.api.AgentVersion;
import com.projectbrain.agent.api.ModelPricing;
import com.projectbrain.agent.api.SpendGuard;
import com.projectbrain.identity.api.RunTokenIssuer;
import com.projectbrain.organization.api.OrgTx;
import com.projectbrain.organization.api.Permission;
import com.projectbrain.project.api.ProjectLookup;
import com.projectbrain.project.api.ProjectStatus;
import com.projectbrain.shared.web.ConflictException;
import com.projectbrain.shared.web.ForbiddenException;
import com.projectbrain.shared.web.NotFoundException;
import com.projectbrain.task.api.TaskContract;
import com.projectbrain.task.api.TaskContractReader;
import com.projectbrain.task.api.TaskRunAccess;
import jakarta.annotation.PreDestroy;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.beans.factory.annotation.Value;
import org.springframework.core.task.TaskRejectedException;
import org.springframework.scheduling.concurrent.ThreadPoolTaskExecutor;
import org.springframework.stereotype.Component;

/** Holds no database transaction while the agent works. */
@Component
class AgentRunWorker {

	private static final Logger log = LoggerFactory.getLogger(AgentRunWorker.class);

	private static final int THREADS = 2;

	private static final int QUEUE = 10;

	private static final int TIME_CAP_SECONDS = 15 * 60;

	/** The token outlives the run's time cap by a minute. */
	private static final int TOKEN_MINUTES = 16;

	/** The AI service accepts this many rejection comments; the newest matter most. */
	static final int MAX_COMMENTS = 100;

	private final OrgTx orgTx;

	private final AgentRunStore runs;

	private final AgentStore agents;

	private final TaskContractReader contracts;

	private final TaskRunAccess tasks;

	private final ProjectLookup projects;

	private final ModelPricing pricing;

	private final SpendGuard spend;

	private final RunTokenIssuer tokens;

	private final AgentAiClient ai;

	private final AgentRunCompletion completion;

	private final String mcpUrl;

	private final ThreadPoolTaskExecutor executor;

	AgentRunWorker(OrgTx orgTx, AgentRunStore runs, AgentStore agents, TaskContractReader contracts,
			TaskRunAccess tasks, ProjectLookup projects, ModelPricing pricing, SpendGuard spend,
			RunTokenIssuer tokens, AgentAiClient ai, AgentRunCompletion completion,
			@Value("${projectbrain.agent.mcp-url:http://localhost:8080/mcp}") String mcpUrl) {
		this.orgTx = orgTx;
		this.runs = runs;
		this.agents = agents;
		this.contracts = contracts;
		this.tasks = tasks;
		this.projects = projects;
		this.pricing = pricing;
		this.spend = spend;
		this.tokens = tokens;
		this.ai = ai;
		this.completion = completion;
		this.mcpUrl = mcpUrl;
		this.executor = new ThreadPoolTaskExecutor();
		executor.setCorePoolSize(THREADS);
		executor.setMaxPoolSize(THREADS);
		executor.setQueueCapacity(QUEUE);
		executor.setThreadNamePrefix("agent-run-");
		executor.initialize();
	}

	/** Returns false, with the run marked failed, when too many runs are already waiting. */
	boolean submit(Job job) {
		try {
			executor.execute(() -> run(job));
			return true;
		}
		catch (TaskRejectedException ex) {
			completion.fail(job.ref(), "BUSY", null);
			return false;
		}
	}

	@PreDestroy
	void stop() {
		executor.shutdown();
	}

	private void run(Job job) {
		try {
			AgentRunRequest request = prepare(job);
			AgentRunResponse response = ai.run(request, step -> completion.recordStep(job.ref(), step));
			completion.complete(job.ref(), response);
		}
		catch (AgentAiException ex) {
			completion.fail(job.ref(), ex.code(), ex.usage());
		}
		catch (ForbiddenException | NotFoundException ex) {
			completion.fail(job.ref(), "ACCESS_REVOKED", null);
		}
		catch (ConflictException ex) {
			completion.fail(job.ref(), "PROJECT_ARCHIVED", null);
		}
		catch (Throwable ex) {
			// An Error must not leave the task blocked by a run that can never finish.
			log.error("Agent run {} failed: {}", job.runId(), ex.getClass().getSimpleName());
			completion.fail(job.ref(), "INTERNAL_ERROR", null);
		}
	}

	/** Re-checks the person's access, then makes the run's token just before it is needed. */
	private AgentRunRequest prepare(Job job) {
		return orgTx.inOrgAs(job.actor(), job.orgId(), Permission.EDIT_TASKS, () -> {
			if (projects.requireStatus(job.orgId(), job.projectId()) == ProjectStatus.ARCHIVED) {
				throw new ConflictException("The project is archived.");
			}
			if (!runs.markRunning(job.orgId(), job.runId())) {
				throw new IllegalStateException("Run is no longer queued");
			}
			AgentVersion version = agents.version(job.orgId(), job.agentVersionId()).orElseThrow();
			TaskContract contract = contracts.version(job.orgId(), job.taskId(), job.contractVersion()).orElseThrow();
			List<String> comments = tasks.rejectionComments(job.orgId(), job.taskId());
			String token = tokens.issue(job.orgId(), job.actor(), job.runId(),
					new HashSet<>(version.allowedTools()), Instant.now().plus(TOKEN_MINUTES, ChronoUnit.MINUTES));
			return new AgentRunRequest(job.runId(), job.projectId(), version.provider(), version.model(),
					version.rolePrompt(), version.playbook(), version.allowedTools(),
					runs.isQa(job.orgId(), job.runId()) ? "TEST_CASES" : contract.outputKind(),
					new Contract(contract.goal(), contract.acceptanceCriteria(), contract.inputs()),
					comments.subList(Math.max(0, comments.size() - MAX_COMMENTS), comments.size()),
					tokenCap(job.orgId(), version), version.maxSteps(), TIME_CAP_SECONDS, mcpUrl, token);
		});
	}

	/**
	 * The smallest of the agent's token limit, what its cost limit buys, and what is left of the monthly budget. The
	 * cost limit is divided by the dearer price, so the run cannot cost more whatever the mix of tokens.
	 */
	long tokenCap(UUID orgId, AgentVersion version) {
		return Math.min(agentCap(version), spend.tokensLeft(orgId));
	}

	/** The agent's own limit: its token limit, and what its cost limit buys at the dearer price. */
	long agentCap(AgentVersion version) {
		long cap = version.maxTokensPerRun();
		BigDecimal price = pricing.find(version.provider(), version.model())
			.map(model -> model.inputUsdPerMillion().max(model.outputUsdPerMillion()))
			.orElse(BigDecimal.ZERO);
		if (price.signum() > 0) {
			BigDecimal bought = version.maxCostUsdPerRun().movePointRight(6).divide(price, 0, RoundingMode.DOWN);
			cap = Math.min(cap, bought.longValue());
		}
		return cap;
	}

	record Job(UUID runId, UUID orgId, UUID projectId, UUID taskId, UUID actor, UUID agentVersionId,
			int contractVersion) {

		RunRef ref() {
			return new RunRef(runId, orgId, actor);
		}

	}

}
