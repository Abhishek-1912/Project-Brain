package com.projectbrain.delivery;

import java.util.Optional;
import java.util.UUID;

import com.projectbrain.delivery.GitHubAppTokens.InstallationToken;
import com.projectbrain.delivery.GitHubClient.RepoRef;
import com.projectbrain.delivery.api.PullRequestReader.TaskPullRequest;
import com.projectbrain.delivery.api.PullRequestReviews;
import com.projectbrain.organization.api.OrgTx;
import com.projectbrain.organization.api.Permission;
import com.projectbrain.task.api.TaskApprovals;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.jdbc.core.simple.JdbcClient;
import org.springframework.stereotype.Service;

@Service
class PullRequestReviewService implements PullRequestReviews {

	static final String APPROVAL_CONTEXT = "project-brain/approval";

	private static final Logger log = LoggerFactory.getLogger(PullRequestReviewService.class);

	private static final UUID NO_PERSON = new UUID(0, 0);

	private static final String REJECTION_WARNING = "Rejected, but the comment could not be posted on GitHub. Add it there by hand.";

	private record Open(TaskPullRequest pr, WorkerStore.Target target) {
	}

	private final OrgTx orgTx;

	private final PullRequestStore pullRequests;

	private final WorkerStore targets;

	private final GitHubAppTokens tokens;

	private final GitHubClient github;

	private final TaskApprovals approvals;

	private final JdbcClient jdbc;

	PullRequestReviewService(OrgTx orgTx, PullRequestStore pullRequests, WorkerStore targets, GitHubAppTokens tokens,
			GitHubClient github, TaskApprovals approvals, JdbcClient jdbc) {
		this.orgTx = orgTx;
		this.pullRequests = pullRequests;
		this.targets = targets;
		this.tokens = tokens;
		this.github = github;
		this.approvals = approvals;
		this.jdbc = jdbc;
	}

	@Override
	public Optional<String> liveHead(UUID orgId, UUID taskId) {
		Optional<Open> open = orgTx.inOrg(orgId, Permission.VIEW, () -> open(orgId, taskId));
		if (open.isEmpty()) {
			return Optional.empty();
		}
		try {
			return Optional.of(github.pullRequest(token(open.get()), ref(open.get()), open.get().pr().number()).headSha());
		}
		catch (GitHubException ex) {
			throw new com.projectbrain.shared.web.ServiceUnavailableException(
					"GitHub did not answer, so the pull request could not be checked. Try again in a moment.");
		}
	}

	@Override
	public void recordApproval(UUID orgId, UUID taskId, String sha) {
		setApproved(orgId, taskId, sha);
	}

	@Override
	public void publishApproval(UUID orgId, UUID taskId, String sha) {
		withOpen(orgId, taskId).ifPresent(open -> {
			try {
				github.setCommitStatus(token(open), ref(open), sha, "success", APPROVAL_CONTEXT,
						"Approved in Project Brain");
			}
			catch (GitHubException ex) {
				log.warn("Could not mark commit approved for task {}: {}", taskId, ex.code());
			}
		});
	}

	@Override
	public Optional<String> publishRejection(UUID orgId, UUID taskId, String reviewerName, String comment) {
		Optional<Open> open = withOpen(orgId, taskId);
		if (open.isEmpty()) {
			return Optional.empty();
		}
		try {
			github.comment(token(open.get()), ref(open.get()), open.get().pr().number(),
					"Changes requested in Project Brain by " + reviewerName + ":\n\n" + comment);
			github.convertToDraft(token(open.get()), ref(open.get()), open.get().pr().number());
			return Optional.empty();
		}
		catch (GitHubException ex) {
			log.warn("Could not post the rejection of task {} on GitHub: {}", taskId, ex.code());
			return Optional.of(REJECTION_WARNING);
		}
	}

	@Override
	public void markStale(UUID orgId, UUID taskId) {
		Optional<Open> open = orgTx.withOrgContext(NO_PERSON, orgId, () -> {
			Optional<Open> found = open(orgId, taskId);
			setApproved(orgId, taskId, null);
			approvals.approvalStale(orgId, taskId);
			return found;
		});
		open.filter(o -> o.pr().approvedSha() != null).ifPresent(o -> {
			try {
				github.setCommitStatus(token(o), ref(o), o.pr().approvedSha(), "pending", APPROVAL_CONTEXT,
						"New commits after approval");
			}
			catch (GitHubException ex) {
				log.warn("Could not clear the approval status for task {}: {}", taskId, ex.code());
			}
		});
	}

	private Optional<Open> withOpen(UUID orgId, UUID taskId) {
		return orgTx.withOrgContext(NO_PERSON, orgId, () -> open(orgId, taskId));
	}

	/** Must run inside an organization transaction. */
	private Optional<Open> open(UUID orgId, UUID taskId) {
		return pullRequests.open(orgId, taskId)
			.flatMap(pr -> targets.target(orgId, taskId).map(target -> new Open(pr, target)));
	}

	private void setApproved(UUID orgId, UUID taskId, String sha) {
		jdbc.sql("""
				UPDATE brain.task_pull_requests SET approved_sha = :sha, updated_at = now()
				WHERE organization_id = :orgId AND task_id = :taskId AND state = 'OPEN'
				""")
			.param("sha", sha, java.sql.Types.VARCHAR)
			.param("orgId", orgId)
			.param("taskId", taskId)
			.update();
	}

	private InstallationToken token(Open open) {
		return tokens.installationToken(open.target().installationId(), open.target().repoId(),
				CodingRunService.SPRING_PERMISSIONS);
	}

	private static RepoRef ref(Open open) {
		return new RepoRef(open.target().owner(), open.target().name());
	}

}
