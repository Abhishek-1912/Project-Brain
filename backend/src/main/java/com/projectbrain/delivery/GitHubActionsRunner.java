package com.projectbrain.delivery;

import java.util.Map;
import java.util.Optional;
import java.util.Set;

import com.projectbrain.delivery.GitHubAppTokens.InstallationToken;
import com.projectbrain.delivery.GitHubClient.RepoRef;
import com.projectbrain.delivery.GitHubClient.WorkflowRun;

/**
 * Runs each worker as a run of the worker workflow in the developer's private workers repository. Only the run id and
 * the one-time ticket are passed. The workflow needs a backend address GitHub can reach.
 */
class GitHubActionsRunner implements WorkerRunner {

	static final String WORKFLOW = "worker.yml";

	private static final String PREFIX = "actions:";

	private static final Set<String> ALIVE = Set.of("queued", "in_progress", "waiting", "requested", "pending");

	private final GitHubAppTokens tokens;

	private final GitHubClient github;

	private final WorkerProperties properties;

	GitHubActionsRunner(GitHubAppTokens tokens, GitHubClient github, WorkerProperties properties) {
		this.tokens = tokens;
		this.github = github;
		this.properties = properties;
	}

	@Override
	public String start(WorkerStart start) {
		try {
			github.dispatchWorkflow(token(), repo(), WORKFLOW, properties.workersRef(),
					Map.of("run_id", start.runId().toString(), "ticket", start.ticket()));
		}
		catch (GitHubException ex) {
			throw new WorkerStartException("GitHub did not start the worker workflow (" + ex.code() + ")");
		}
		return PREFIX + start.runId();
	}

	@Override
	public void stop(String handle) {
		find(handle).filter(run -> ALIVE.contains(run.status()))
			.ifPresent(run -> github.cancelWorkflowRun(token(), repo(), run.id()));
	}

	@Override
	public boolean isAlive(String handle) {
		return find(handle).map(run -> ALIVE.contains(run.status())).orElse(false);
	}

	/** The workflow names its runs "worker <run id>". */
	private Optional<WorkflowRun> find(String handle) {
		if (handle == null || !handle.startsWith(PREFIX)) {
			return Optional.empty();
		}
		try {
			return github.findWorkflowRun(token(), repo(), WORKFLOW, "worker " + handle.substring(PREFIX.length()));
		}
		catch (GitHubException ex) {
			return Optional.empty();
		}
	}

	private InstallationToken token() {
		if (properties.workersInstallationId() == null) {
			throw new WorkerStartException("GITHUB_WORKERS_INSTALLATION_ID is not set");
		}
		return tokens.installationTokenForName(properties.workersInstallationId(), repo().name(),
				Map.of("actions", "write"));
	}

	private RepoRef repo() {
		String[] parts = properties.workersRepo() == null ? new String[0] : properties.workersRepo().split("/");
		if (parts.length != 2) {
			throw new WorkerStartException("GITHUB_WORKERS_REPO must be owner/name");
		}
		return new RepoRef(parts[0], parts[1]);
	}

}
