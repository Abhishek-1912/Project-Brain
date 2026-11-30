package com.projectbrain.delivery;

import java.util.Map;
import java.util.UUID;

import com.projectbrain.agent.api.CodingRunSupport;
import com.projectbrain.agent.api.CodingRunSupport.Brief;
import com.projectbrain.agent.api.CodingRunSupport.ModelRelay;
import com.projectbrain.agent.api.CodingRunSupport.StepResult;
import com.projectbrain.agent.api.CodingRunSupport.WorkerStep;
import com.projectbrain.delivery.GitHubAppTokens.InstallationToken;
import com.projectbrain.delivery.WorkerController.Caps;
import com.projectbrain.delivery.WorkerController.ClaimResponse;
import com.projectbrain.delivery.WorkerController.ContractView;
import com.projectbrain.delivery.WorkerController.RepoView;
import com.projectbrain.delivery.WorkerController.StepRequest;
import com.projectbrain.delivery.WorkerTickets.Redeemed;
import com.projectbrain.identity.api.AccessTokenResolver.ResolvedToken;
import com.projectbrain.organization.api.OrgTx;
import com.projectbrain.shared.web.ConflictException;
import com.projectbrain.shared.web.ServiceUnavailableException;
import com.projectbrain.shared.web.UnprocessableException;
import tools.jackson.databind.JsonNode;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.stereotype.Service;

/** A coding worker claims its run, then reports steps and heartbeats with the run's token. */
@Service
class WorkerRunService {

	private static final Logger log = LoggerFactory.getLogger(WorkerRunService.class);

	/** The worker pushes commits and nothing else. */
	private static final Map<String, String> CONTENTS_WRITE = Map.of("contents", "write");

	private static final int MAX_CALL_CHARS = 400_000;

	private static final int MAX_OUTPUT_TOKENS = 32_000;

	private final WorkerTickets tickets;

	private final WorkerStore store;

	private final CodingRunSupport runs;

	private final GitHubAppTokens githubTokens;

	private final WorkerProperties limits;

	private final OrgTx orgTx;

	WorkerRunService(WorkerTickets tickets, WorkerStore store, CodingRunSupport runs, GitHubAppTokens githubTokens,
			WorkerProperties limits, OrgTx orgTx) {
		this.tickets = tickets;
		this.store = store;
		this.runs = runs;
		this.githubTokens = githubTokens;
		this.limits = limits;
		this.orgTx = orgTx;
	}

	ClaimResponse claim(UUID runId, String ticket) {
		Redeemed redeemed = tickets.redeem(ticket)
			.filter(r -> r.runId().equals(runId))
			.orElseThrow(WorkerAccessDenied::new);
		Brief brief;
		try {
			brief = runs.start(redeemed.orgId(), runId, redeemed.requestedBy(), limits.maxSteps(), limits.timeSeconds());
		}
		catch (RuntimeException ex) {
			// The person lost access, the project was archived, or the run moved on.
			runs.end(redeemed.orgId(), runId, redeemed.requestedBy(), "FAILED", "ACCESS_REVOKED");
			throw new WorkerAccessDenied();
		}
		WorkerStore.Target target = orgTx.withOrgContext(redeemed.requestedBy(), redeemed.orgId(),
				() -> store.target(redeemed.orgId(), brief.taskId()))
			.orElse(null);
		InstallationToken github;
		try {
			if (target == null) {
				throw new GitHubException(0, "NOT_FOUND");
			}
			github = githubTokens.installationToken(target.installationId(), target.repoId(), CONTENTS_WRITE);
		}
		catch (GitHubException ex) {
			log.warn("Coding run {} could not get a GitHub token: {}", runId, ex.code());
			runs.end(redeemed.orgId(), runId, redeemed.requestedBy(), "FAILED", "GITHUB_ERROR");
			throw new ServiceUnavailableException("GitHub did not give a token for this run.");
		}
		return new ClaimResponse(brief.runToken(), github.token(), github.expiresAt(),
				new RepoView(target.owner(), target.name(),
						"https://github.com/" + target.owner() + "/" + target.name() + ".git"),
				target.branch(), new ContractView(brief.goal(), brief.acceptanceCriteria(), brief.inputs()),
				brief.rolePrompt(), brief.playbook(), brief.rejectionComments(),
				new Caps(limits.timeSeconds(), brief.maxSteps(), limits.commandSeconds()), brief.tokenCap(),
				brief.allowedTools(), brief.provider(), brief.model());
	}

	void step(ResolvedToken token, UUID runId, StepRequest request) {
		requireRun(token, runId);
		StepResult result = runs.recordStep(token.orgId(), runId, token.userId(), limits.maxSteps(),
				new WorkerStep(request.step(), request.kind(), request.toolName(), request.summary(), request.link(),
						request.inputTokens(), request.outputTokens(), request.durationMs(), request.outcome()));
		if (result == StepResult.RUN_ENDED) {
			throw new WorkerAccessDenied();
		}
		if (result == StepResult.OVER_CAP) {
			throw new ConflictException("The run reached its step limit.");
		}
	}

	/** The worker's model call, relayed to the AI service. The run's provider and model are added here. */
	ModelRelay model(ResolvedToken token, UUID runId, JsonNode call) {
		requireRun(token, runId);
		if (call == null || !call.path("messages").isArray() || call.path("messages").isEmpty()
				|| !call.path("maxOutputTokens").canConvertToInt() || call.path("maxOutputTokens").asInt() < 1
				|| call.path("maxOutputTokens").asInt() > MAX_OUTPUT_TOKENS || call.has("provider")
				|| call.has("model")) {
			throw new UnprocessableException("A model call needs messages and maxOutputTokens from 1 to 32000.");
		}
		if (call.toString().length() > MAX_CALL_CHARS) {
			throw new UnprocessableException("A model call may be at most 400 KB.");
		}
		ModelRelay relay = runs.relayModel(token.orgId(), runId, token.userId(), call);
		if (relay.outcome() == ModelRelay.Outcome.RUN_ENDED) {
			throw new WorkerAccessDenied();
		}
		return relay;
	}

	void heartbeat(ResolvedToken token, UUID runId) {
		requireRun(token, runId);
		if (!runs.heartbeat(token.orgId(), runId, token.userId())) {
			throw new WorkerAccessDenied();
		}
	}

	private static void requireRun(ResolvedToken token, UUID runId) {
		if (token == null || !token.isAgentRun() || !runId.equals(token.runId())) {
			throw new WorkerAccessDenied();
		}
	}

}
