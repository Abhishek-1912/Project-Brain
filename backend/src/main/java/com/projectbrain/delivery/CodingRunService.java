package com.projectbrain.delivery;

import java.util.Locale;
import java.util.Map;
import java.util.Optional;
import java.util.UUID;
import java.util.stream.Collectors;

import com.projectbrain.agent.api.CodingRunSupport;
import com.projectbrain.audit.api.AuditLog;
import com.projectbrain.delivery.GitHubAppTokens.InstallationToken;
import com.projectbrain.delivery.GitHubClient.PullRequest;
import com.projectbrain.delivery.GitHubClient.RepoRef;
import com.projectbrain.delivery.api.CodingRuns;
import com.projectbrain.delivery.api.PullRequestReader.TaskPullRequest;
import com.projectbrain.delivery.api.RepositoryReader.LinkedRepository;
import com.projectbrain.organization.api.OrgTx;
import com.projectbrain.organization.api.Permission;
import com.projectbrain.shared.web.ConflictException;
import com.projectbrain.task.api.TaskContract;
import com.projectbrain.task.api.TaskContractReader;
import com.projectbrain.task.api.TaskRunAccess;
import com.projectbrain.task.api.TaskRunAccess.RunnableTask;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.beans.factory.annotation.Value;
import org.springframework.stereotype.Service;

/** Opens the branch and draft pull request of a coding run, starts its worker, and stops it. */
@Service
class CodingRunService implements CodingRuns {

	/** What Spring itself does on GitHub: create branches and commits, manage pull requests, set commit statuses. */
	static final Map<String, String> SPRING_PERMISSIONS = Map.of("contents", "write", "pull_requests", "write",
			"statuses", "write");

	private static final Logger log = LoggerFactory.getLogger(CodingRunService.class);

	private static final String CODE_CHANGE = "CODE_CHANGE";

	private static final UUID NO_PERSON = new UUID(0, 0);

	private static final String UNREACHABLE = "Project Brain cannot reach the linked repository. Re-check it on the project screen.";

	private record Context(RunnableTask task, TaskContract contract, LinkedRepository repo,
			Optional<TaskPullRequest> open, int sameName) {
	}

	private final OrgTx orgTx;

	private final RepositoryStore repositories;

	private final PullRequestStore pullRequests;

	private final WorkerStore workers;

	private final WorkerTickets tickets;

	private final WorkerSlots slots;

	private final WorkerRunner runner;

	private final WorkerProperties properties;

	private final GitHubAppTokens tokens;

	private final GitHubClient github;

	private final TaskRunAccess tasks;

	private final TaskContractReader contracts;

	private final CodingRunSupport runs;

	private final AuditLog auditLog;

	private final org.springframework.context.ApplicationEventPublisher events;

	private final String appUrl;

	private final WorkerTokens workerTokens;

	CodingRunService(OrgTx orgTx, RepositoryStore repositories, PullRequestStore pullRequests, WorkerStore workers,
			WorkerTickets tickets, WorkerSlots slots, WorkerRunner runner, WorkerProperties properties,
			GitHubAppTokens tokens, GitHubClient github, TaskRunAccess tasks, TaskContractReader contracts,
			CodingRunSupport runs, AuditLog auditLog, org.springframework.context.ApplicationEventPublisher events,
			@Value("${projectbrain.app-url:http://localhost:5173}") String appUrl, WorkerTokens workerTokens) {
		this.workerTokens = workerTokens;
		this.events = events;
		this.orgTx = orgTx;
		this.repositories = repositories;
		this.pullRequests = pullRequests;
		this.workers = workers;
		this.tickets = tickets;
		this.slots = slots;
		this.runner = runner;
		this.properties = properties;
		this.tokens = tokens;
		this.github = github;
		this.tasks = tasks;
		this.contracts = contracts;
		this.runs = runs;
		this.auditLog = auditLog;
		this.appUrl = appUrl.replaceAll("/+$", "");
	}

	@Override
	public Optional<Reservation> reserve(UUID orgId, UUID taskId, UUID runId) {
		Optional<LinkedRepository> repo = orgTx.inOrg(orgId, Permission.EDIT_TASKS, () -> {
			Optional<TaskContract> contract = contracts.current(orgId, taskId);
			if (contract.isEmpty() || !CODE_CHANGE.equals(contract.get().outputKind())) {
				return Optional.<LinkedRepository>empty();
			}
			Optional<RunnableTask> task = tasks.find(orgId, taskId);
			if (task.isEmpty()) {
				return Optional.<LinkedRepository>empty();
			}
			return Optional.of(repositories.find(orgId, task.get().projectId())
				.orElseThrow(() -> new ConflictException("Link a GitHub repository to this project first.")));
		});
		if (repo.isEmpty()) {
			return Optional.empty();
		}
		hold(repo.get(), runId);
		return Optional.of(new Reservation(orgId, taskId, runId));
	}

	@Override
	public Optional<Reservation> reserveQa(UUID orgId, UUID taskId, UUID runId) {
		Optional<LinkedRepository> repo = orgTx.inOrg(orgId, Permission.EDIT_TASKS, () -> {
			if (pullRequests.open(orgId, taskId).isEmpty()) {
				return Optional.<LinkedRepository>empty();
			}
			return tasks.find(orgId, taskId).flatMap(task -> repositories.find(orgId, task.projectId()));
		});
		if (repo.isEmpty()) {
			return Optional.empty();
		}
		hold(repo.get(), runId);
		return Optional.of(new Reservation(orgId, taskId, runId, true));
	}

	private void hold(LinkedRepository repo, UUID runId) {
		try {
			github.repo(token(repo), repo.owner(), repo.name());
		}
		catch (GitHubException ex) {
			throw new ConflictException(UNREACHABLE);
		}
		if (!slots.tryAcquire(runId)) {
			throw new ConflictException("A coding agent is already running. Try again when it finishes.");
		}
	}

	@Override
	public void cancel(Reservation reservation) {
		slots.release(reservation.runId());
	}

	@Override
	public void launch(Reservation reservation, UUID actor) {
		UUID orgId = reservation.orgId();
		UUID runId = reservation.runId();
		String failure = "GITHUB_ERROR";
		try {
			Context context = orgTx.withOrgContext(actor, orgId, () -> {
				RunnableTask task = tasks.find(orgId, reservation.taskId()).orElseThrow();
				LinkedRepository repo = repositories.find(orgId, task.projectId()).orElseThrow();
				Optional<TaskPullRequest> open = pullRequests.open(orgId, task.id());
				return new Context(task, contracts.current(orgId, task.id()).orElseThrow(), repo, open,
						open.isPresent() ? 0 : pullRequests.branchesNamed(orgId, repo.id(), branchName(task)));
			});
			InstallationToken token = token(context.repo());
			RepoRef ref = new RepoRef(context.repo().owner(), context.repo().name());
			if (reservation.qa()) {
				// A QA run adds tests to the open pull request as it stands, draft or not.
				context.open().orElseThrow();
			}
			else if (context.open().isPresent()) {
				draft(token, ref, context.open().get().number());
			}
			else {
				openPullRequest(orgId, actor, context, token, ref);
			}
			String ticket = orgTx.withOrgContext(actor, orgId, () -> tickets.issue(orgId, runId));
			failure = "WORKER_START_FAILED";
			String handle = runner.start(new WorkerStart(runId, ticket, properties.backendUrl(), properties.limits()));
			runs.attachWorker(orgId, runId, actor, handle);
		}
		catch (RuntimeException ex) {
			log.warn("Coding run {} could not start: {} {}", runId, failure, ex.getClass().getSimpleName());
			runs.end(orgId, runId, actor, "FAILED", failure);
			slots.release(runId);
		}
	}

	@Override
	public boolean isCodingRun(UUID orgId, UUID runId) {
		return workers.hasTicket(orgId, runId);
	}

	@Override
	public void stopWorker(UUID orgId, UUID runId) {
		workerTokens.revoke(runId);
		try {
			// Reads only the run's worker handle, so no person's context is needed.
			Optional<String> handle = orgTx.withOrgContext(NO_PERSON, orgId,
					() -> workers.run(orgId, runId).map(WorkerStore.RunInfo::handle));
			handle.ifPresent(runner::stop);
		}
		finally {
			slots.release(runId);
		}
	}

	private void openPullRequest(UUID orgId, UUID actor, Context context, InstallationToken token, RepoRef ref) {
		RunnableTask task = context.task();
		String base = branchName(task);
		String branch = context.sameName() == 0 ? base : base + "-" + (context.sameName() + 1);
		// An earlier attempt may have left the branch, or its pull request, on GitHub before it could be recorded.
		String head;
		try {
			head = github.createBranchWithEmptyCommit(token, ref, context.repo().defaultBranch(), branch,
					"Start: " + task.title());
		}
		catch (GitHubException ex) {
			if (!"CONFLICT".equals(ex.code())) {
				throw ex;
			}
			head = github.branchHead(token, ref, branch);
		}
		PullRequest pr;
		try {
			pr = github.openDraftPullRequest(token, ref, branch, context.repo().defaultBranch(), cut(task.title(), 256),
					body(orgId, task, context.contract()));
		}
		catch (GitHubException ex) {
			if (!"CONFLICT".equals(ex.code())) {
				throw ex;
			}
			pr = github.findOpenPullRequest(token, ref, branch).orElseThrow(() -> ex);
		}
		String startHead = head;
		PullRequest opened = pr;
		orgTx.withOrgContext(actor, orgId, () -> {
			pullRequests.insert(orgId, task.projectId(), task.id(), context.repo().id(), branch, opened.number(),
					opened.url(), startHead);
			auditLog.recordAs(actor, orgId, "PULL_REQUEST_OPENED", "TASK", task.id(),
					Map.of("number", opened.number(), "branch", branch));
			return null;
		});
		events.publishEvent(new com.projectbrain.delivery.api.PullRequestOpenedEvent(orgId, task.id(), opened.number(),
				opened.url()));
	}

	/** A later run works on the same pull request, as a draft again until it finishes. */
	private void draft(InstallationToken token, RepoRef ref, int number) {
		try {
			github.convertToDraft(token, ref, number);
		}
		catch (GitHubException ex) {
			// Already a draft, or GitHub refused: the worker can still push to the branch.
			log.info("Pull request {} was not set back to draft: {}", number, ex.code());
		}
	}

	private String body(UUID orgId, RunnableTask task, TaskContract contract) {
		String criteria = contract.acceptanceCriteria().stream().map(c -> "- [ ] " + c).collect(Collectors.joining("\n"));
		return "Opened by Project Brain for the task **" + task.title() + "**.\n\n"
				+ appUrl + "/orgs/" + orgId + "/projects/" + task.projectId() + "?task=" + task.id() + "\n\n"
				+ "## Goal\n\n" + contract.goal() + "\n\n## Acceptance criteria\n\n" + criteria + "\n\n"
				+ "A person with the task's job role reviews and approves this in Project Brain. Merge it here after that.";
	}

	static String branchName(RunnableTask task) {
		String slug = task.title().toLowerCase(Locale.ROOT).replaceAll("[^a-z0-9]+", "-").replaceAll("^-+|-+$", "");
		if (slug.length() > 40) {
			slug = slug.substring(0, 40).replaceAll("-+$", "");
		}
		return "pb/" + task.id().toString().substring(0, 8) + "-" + (slug.isEmpty() ? "task" : slug);
	}

	private InstallationToken token(LinkedRepository repo) {
		return tokens.installationToken(repo.installationId(), repo.repoId(), SPRING_PERMISSIONS);
	}

	private static String cut(String value, int max) {
		return value.length() <= max ? value : value.substring(0, max);
	}

}
