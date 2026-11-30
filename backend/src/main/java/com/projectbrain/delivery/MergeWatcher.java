package com.projectbrain.delivery;

import java.util.HashMap;
import java.util.List;
import java.util.Map;
import java.util.Optional;
import java.util.UUID;

import com.projectbrain.agent.api.CodingRunSupport;
import com.projectbrain.agent.api.CodingRunSupport.ActiveRun;
import com.projectbrain.audit.api.AuditLog;
import com.projectbrain.delivery.GitHubAppTokens.InstallationToken;
import com.projectbrain.delivery.GitHubClient.PullRequest;
import com.projectbrain.delivery.GitHubClient.RepoRef;
import com.projectbrain.delivery.api.PullRequestReviews;
import com.projectbrain.delivery.api.TaskDeliveredEvent;
import com.projectbrain.organization.api.OrgTx;
import com.projectbrain.task.api.TaskApprovals;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.beans.factory.annotation.Value;
import org.springframework.context.ApplicationEventPublisher;
import org.springframework.jdbc.core.simple.JdbcClient;
import org.springframework.scheduling.annotation.Scheduled;
import org.springframework.stereotype.Component;

/**
 * Follows every open pull request on GitHub: a merge makes the task Done, a close without merge sends it back to
 * work, and new commits after approval send it back to review. GitHub cannot call a laptop, so this asks instead.
 * Assumes one backend instance, like the other background jobs.
 */
@Component
class MergeWatcher {

	private static final Logger log = LoggerFactory.getLogger(MergeWatcher.class);

	private static final UUID NO_PERSON = new UUID(0, 0);

	private record Watched(UUID orgId, UUID taskId, UUID id, int number, String headSha, String approvedSha,
			String owner, String name, long repoId, long installationId) {
	}

	private final JdbcClient jdbc;

	private final OrgTx orgTx;

	private final GitHubAppTokens tokens;

	private final GitHubClient github;

	private final GitHubProperties properties;

	private final CodingRunSupport runs;

	private final CodingRunService coding;

	private final TaskApprovals approvals;

	private final PullRequestReviews reviews;

	private final PullRequestStore pullRequests;

	private final AuditLog auditLog;

	private final ApplicationEventPublisher events;

	private final boolean enabled;

	MergeWatcher(JdbcClient jdbc, OrgTx orgTx, GitHubAppTokens tokens, GitHubClient github, GitHubProperties properties,
			CodingRunSupport runs, CodingRunService coding, TaskApprovals approvals, PullRequestReviews reviews,
			PullRequestStore pullRequests, AuditLog auditLog, ApplicationEventPublisher events,
			@Value("${projectbrain.github.watch-enabled:true}") boolean enabled) {
		this.jdbc = jdbc;
		this.orgTx = orgTx;
		this.tokens = tokens;
		this.github = github;
		this.properties = properties;
		this.runs = runs;
		this.coding = coding;
		this.approvals = approvals;
		this.reviews = reviews;
		this.pullRequests = pullRequests;
		this.auditLog = auditLog;
		this.events = events;
		this.enabled = enabled;
	}

	@Scheduled(fixedDelayString = "${projectbrain.github.watch-interval:120s}",
			initialDelayString = "${projectbrain.github.watch-interval:120s}")
	void scheduled() {
		if (enabled && properties.configured()) {
			checkAll();
		}
	}

	void checkAll() {
		List<Watched> open = jdbc.sql("""
				SELECT org_id, task_id, pull_request_id, number, head_sha, approved_sha, github_owner, github_repo,
				    github_repo_id, installation_id
				FROM brain.open_pull_requests()
				""")
			.query((row, n) -> new Watched(row.getObject("org_id", UUID.class), row.getObject("task_id", UUID.class),
					row.getObject("pull_request_id", UUID.class), row.getInt("number"), row.getString("head_sha"),
					row.getString("approved_sha"), row.getString("github_owner"), row.getString("github_repo"),
					row.getLong("github_repo_id"), row.getLong("installation_id")))
			.list();
		for (Watched watched : open) {
			try {
				check(watched);
			}
			catch (RuntimeException ex) {
				// GitHub may be down for one repository; the others go on, and this one is tried next round.
				log.warn("Could not check pull request {} of task {}: {}", watched.number(), watched.taskId(),
						ex.getClass().getSimpleName());
			}
		}
	}

	private void check(Watched watched) {
		InstallationToken token = tokens.installationToken(watched.installationId(), watched.repoId(),
				CodingRunService.SPRING_PERMISSIONS);
		PullRequest pr = github.pullRequest(token, new RepoRef(watched.owner(), watched.name()), watched.number());
		if (pr.merged()) {
			merged(watched, pr);
		}
		else if ("closed".equals(pr.state())) {
			closed(watched);
		}
		else if (!pr.headSha().equals(watched.headSha())) {
			if (watched.approvedSha() != null) {
				reviews.markStale(watched.orgId(), watched.taskId());
			}
			orgTx.withOrgContext(NO_PERSON, watched.orgId(), () -> {
				pullRequests.updateHead(watched.orgId(), watched.id(), pr.headSha());
				approvals.newCommits(watched.orgId(), watched.taskId(), pr.headSha());
				return null;
			});
		}
	}

	private void merged(Watched watched, PullRequest pr) {
		stopActiveRun(watched);
		boolean approved = watched.approvedSha() != null && watched.approvedSha().equals(pr.headSha());
		orgTx.withOrgContext(NO_PERSON, watched.orgId(), () -> {
			jdbc.sql("""
					UPDATE brain.task_pull_requests SET state = 'MERGED', merged_sha = :merged, head_sha = :head,
					    updated_at = now()
					WHERE organization_id = :orgId AND id = :id
					""")
				.param("merged", pr.mergeCommitSha() == null ? pr.headSha() : pr.mergeCommitSha())
				.param("head", pr.headSha())
				.param("orgId", watched.orgId())
				.param("id", watched.id())
				.update();
			approvals.delivered(watched.orgId(), watched.taskId());
			audit(watched, "PULL_REQUEST_MERGED", Map.of("approved", approved));
			return null;
		});
		events.publishEvent(new TaskDeliveredEvent(watched.orgId(), watched.taskId()));
	}

	private void closed(Watched watched) {
		orgTx.withOrgContext(NO_PERSON, watched.orgId(), () -> {
			jdbc.sql("""
					UPDATE brain.task_pull_requests SET state = 'CLOSED', updated_at = now()
					WHERE organization_id = :orgId AND id = :id
					""")
				.param("orgId", watched.orgId())
				.param("id", watched.id())
				.update();
			if (runs.activeRun(watched.orgId(), watched.taskId()).isEmpty()) {
				approvals.closedUnmerged(watched.orgId(), watched.taskId());
			}
			audit(watched, "PULL_REQUEST_CLOSED", Map.of());
			return null;
		});
	}

	/** A merge ends the work, so an agent still running on the task is stopped first. */
	private void stopActiveRun(Watched watched) {
		Optional<ActiveRun> active = orgTx.withOrgContext(NO_PERSON, watched.orgId(),
				() -> runs.activeRun(watched.orgId(), watched.taskId()));
		active.ifPresent(run -> {
			runs.end(watched.orgId(), run.runId(), run.requestedBy(), "FAILED", "STOPPED");
			coding.stopWorker(watched.orgId(), run.runId());
		});
	}

	/**
	 * Recorded in the name of the person who started the task's newest agent run, since the change came from GitHub and
	 * every audit record names a person. source says so.
	 */
	private void audit(Watched watched, String action, Map<String, Object> extra) {
		runs.lastRequester(watched.orgId(), watched.taskId()).ifPresent(actor -> {
			Map<String, Object> metadata = new HashMap<>(extra);
			metadata.put("source", "GITHUB");
			metadata.put("number", watched.number());
			auditLog.recordAs(actor, watched.orgId(), action, "TASK", watched.taskId(), metadata);
		});
	}

}
