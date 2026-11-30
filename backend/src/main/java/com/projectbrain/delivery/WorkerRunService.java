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
import com.projectbrain.delivery.WorkerController.CheckReport;
import com.projectbrain.delivery.WorkerController.FinishRequest;
import com.projectbrain.delivery.GitHubClient.ChangedFile;
import com.projectbrain.delivery.GitHubClient.RepoRef;
import com.projectbrain.delivery.api.PullRequestReader.TaskPullRequest;
import com.projectbrain.delivery.WorkerController.RepoView;
import com.projectbrain.delivery.WorkerController.StepRequest;
import com.projectbrain.delivery.WorkerTickets.Redeemed;
import com.projectbrain.identity.api.AccessTokenResolver.ResolvedToken;
import com.projectbrain.organization.api.OrgTx;
import com.projectbrain.quality.api.AutomatedResults;
import com.projectbrain.quality.api.NewCase;
import com.projectbrain.quality.api.RoundView;
import com.projectbrain.quality.api.Testing;
import com.projectbrain.shared.web.ConflictException;
import com.projectbrain.shared.web.ServiceUnavailableException;
import com.projectbrain.shared.web.UnprocessableException;
import java.util.List;

import tools.jackson.databind.JsonNode;
import tools.jackson.databind.json.JsonMapper;
import tools.jackson.databind.node.ObjectNode;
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

	private final PullRequestStore pullRequests;

	private final GitHubClient github;

	private final CodingRunService coding;

	private final JsonMapper json;

	private final WorkerTokens workerTokens;

	private final Testing testing;

	WorkerRunService(WorkerTickets tickets, WorkerStore store, CodingRunSupport runs, GitHubAppTokens githubTokens,
			WorkerProperties limits, OrgTx orgTx, PullRequestStore pullRequests, GitHubClient github,
			CodingRunService coding, JsonMapper json, WorkerTokens workerTokens, Testing testing) {
		this.testing = testing;
		this.workerTokens = workerTokens;
		this.pullRequests = pullRequests;
		this.github = github;
		this.coding = coding;
		this.json = json;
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
			coding.stopWorker(redeemed.orgId(), runId);
			throw new WorkerAccessDenied();
		}
		WorkerStore.Target target = orgTx.withOrgContext(redeemed.requestedBy(), redeemed.orgId(),
				() -> store.target(redeemed.orgId(), brief.taskId()))
			.orElse(null);
		record Mode(String name, String baseSha) {
		}
		Mode mode = orgTx.withOrgContext(redeemed.requestedBy(), redeemed.orgId(), () -> {
			String name = store.run(redeemed.orgId(), runId).map(WorkerStore.RunInfo::mode).orElse("DEVELOP");
			String base = "QA".equals(name) ? testing.open(redeemed.orgId(), brief.taskId())
				.map(RoundView::startSha)
				.orElse(null) : null;
			return new Mode(name, base);
		});
		InstallationToken github;
		try {
			if (target == null) {
				throw new GitHubException(0, "NOT_FOUND");
			}
			// Its own token, never shared with another run, revoked when the run ends.
			github = githubTokens.freshInstallationToken(target.installationId(), target.repoId(), CONTENTS_WRITE);
			workerTokens.hold(runId, github);
		}
		catch (GitHubException ex) {
			log.warn("Coding run {} could not get a GitHub token: {}", runId, ex.code());
			runs.end(redeemed.orgId(), runId, redeemed.requestedBy(), "FAILED", "GITHUB_ERROR");
			coding.stopWorker(redeemed.orgId(), runId);
			throw new ServiceUnavailableException("GitHub did not give a token for this run.");
		}
		return new ClaimResponse(brief.runToken(), github.token(), github.expiresAt(),
				new RepoView(target.owner(), target.name(),
						"https://github.com/" + target.owner() + "/" + target.name() + ".git"),
				target.branch(), new ContractView(brief.goal(), brief.acceptanceCriteria(), brief.inputs()),
				brief.rolePrompt(), brief.playbook(), brief.rejectionComments(),
				new Caps(limits.timeSeconds(), brief.maxSteps(), limits.commandSeconds()), brief.tokenCap(),
				brief.allowedTools(), brief.provider(), brief.model(), mode.name(), mode.baseSha());
	}

	void step(ResolvedToken token, UUID runId, StepRequest request) {
		requireRun(token, runId);
		StepResult result = runs.recordStep(token.orgId(), runId, token.userId(), limits.maxSteps(),
				new WorkerStep(request.step(), request.kind(), request.toolName(), request.summary(), request.link(),
						request.inputTokens(), request.outputTokens(), request.durationMs(), request.outcome()));
		if (result == StepResult.RUN_ENDED) {
			coding.stopWorker(token.orgId(), runId);
			throw new WorkerAccessDenied();
		}
		if (result == StepResult.OVER_CAP) {
			coding.stopWorker(token.orgId(), runId);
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

	/**
	 * The worker's last word. A finished run must end at the branch's real head; its pull request then becomes ready
	 * for review and the task goes to review. Any other outcome gives the task back and leaves the draft as it is.
	 */
	void finish(ResolvedToken token, UUID runId, FinishRequest request) {
		requireRun(token, runId);
		UUID orgId = token.orgId();
		UUID actor = token.userId();
		try {
			if (!"SUCCEEDED".equals(request.outcome())) {
				String code = request.errorCode() != null ? request.errorCode()
						: "FAILED".equals(request.outcome()) ? "WORKER_ERROR" : null;
				runs.end(orgId, runId, actor, request.outcome(), code, request.reason());
				return;
			}
			record Found(UUID taskId, WorkerStore.Target target, TaskPullRequest pr, boolean qa) {
			}
			Found found = orgTx.withOrgContext(actor, orgId, () -> {
				WorkerStore.RunInfo run = store.run(orgId, runId).orElseThrow();
				return new Found(run.taskId(), store.target(orgId, run.taskId()).orElseThrow(),
						pullRequests.open(orgId, run.taskId()).orElseThrow(), "QA".equals(run.mode()));
			});
			RepoRef ref = new RepoRef(found.target().owner(), found.target().name());
			InstallationToken github = githubTokens.installationToken(found.target().installationId(),
					found.target().repoId(), CodingRunService.SPRING_PERMISSIONS);
			if (!request.headSha().equals(this.github.branchHead(github, ref, found.target().branch()))) {
				runs.end(orgId, runId, actor, "FAILED", "HEAD_MISMATCH");
				return;
			}
			if (found.qa()) {
				finishQa(orgId, runId, actor, found.taskId(), github, ref, request);
				return;
			}
			this.github.markReadyForReview(github, ref, found.pr().number());
			List<ChangedFile> files = this.github.changedFiles(github, ref, found.pr().number());
			ObjectNode content = json.createObjectNode();
			content.putObject("pullRequest").put("number", found.pr().number()).put("url", found.pr().url());
			content.put("branch", found.target().branch());
			content.put("headSha", request.headSha());
			content.set("changedFiles", json.valueToTree(files));
			content.set("checks", json.valueToTree(request.checks()));
			content.put("summary", request.summary());
			content.set("criteria", json.valueToTree(request.criteriaReport()));
			orgTx.withOrgContext(actor, orgId, () -> {
				pullRequests.updateHead(orgId, found.pr().id(), request.headSha());
				return null;
			});
			runs.submit(orgId, runId, actor, content);
		}
		catch (GitHubException | java.util.NoSuchElementException ex) {
			log.warn("Coding run {} could not finish: {}", runId, ex.getClass().getSimpleName());
			runs.end(orgId, runId, actor, "FAILED", "GITHUB_ERROR");
		}
		finally {
			coding.stopWorker(orgId, runId);
		}
	}

	/**
	 * A QA run may only have added or changed tests. Its results and test cases go on the open round; the task stays
	 * in testing and the pull request is left as it is. Product changes fail the run and the round.
	 */
	private void finishQa(UUID orgId, UUID runId, UUID actor, UUID taskId, InstallationToken github, RepoRef ref,
			FinishRequest request) {
		RoundView round = orgTx.withOrgContext(actor, orgId, () -> testing.open(orgId, taskId).orElseThrow());
		List<String> product = (round.startSha() == null ? List.<ChangedFile>of()
				: this.github.compare(github, ref, round.startSha(), request.headSha()))
			.stream()
			.map(ChangedFile::path)
			.filter(path -> !QaPaths.isTestPath(path))
			.toList();
		if (!product.isEmpty()) {
			runs.end(orgId, runId, actor, "FAILED", "QA_CHANGED_PRODUCT_CODE");
			orgTx.withOrgContext(actor, orgId, () -> {
				testing.failByAgent(orgId, round.id(), actor, "QA agent changed non-test files: "
						+ String.join(", ", product.subList(0, Math.min(10, product.size()))));
				return null;
			});
			return;
		}
		List<NewCase> cases = request.testCases() == null ? List.of()
				: request.testCases()
					.stream()
					.map(item -> new NewCase(item.title().strip(), item.steps(), item.expectedResult()))
					.toList();
		orgTx.withOrgContext(actor, orgId, () -> {
			pullRequests.open(orgId, taskId).ifPresent(pr -> pullRequests.updateHead(orgId, pr.id(), request.headSha()));
			testing.recordQaResult(orgId, round.id(), runId, request.headSha(), results(request.checks()), cases);
			return null;
		});
		runs.succeedWithoutSubmission(orgId, runId, actor);
	}

	private static AutomatedResults results(List<CheckReport> checks) {
		Integer passed = null;
		Integer failed = null;
		Integer skipped = null;
		Boolean lint = null;
		StringBuilder tail = new StringBuilder();
		for (CheckReport check : checks) {
			if (check.name().toLowerCase(java.util.Locale.ROOT).contains("lint")) {
				lint = (lint == null || lint) && (check.failed() == null || check.failed() == 0);
			}
			else {
				passed = add(passed, check.passed());
				failed = add(failed, check.failed());
				if (check.total() != null && check.passed() != null) {
					int rest = check.total() - check.passed() - (check.failed() == null ? 0 : check.failed());
					skipped = add(skipped, Math.max(0, rest));
				}
			}
			if (check.outputTail() != null) {
				tail.append(tail.isEmpty() ? "" : "\n").append(check.outputTail());
			}
		}
		String text = tail.length() <= 8000 ? tail.toString() : tail.substring(tail.length() - 8000);
		return new AutomatedResults(passed, failed, skipped, lint, text.isEmpty() ? null : text);
	}

	private static Integer add(Integer total, Integer value) {
		return value == null ? total : (total == null ? 0 : total) + value;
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
