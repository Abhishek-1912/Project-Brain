package com.projectbrain.delivery;

import java.util.List;
import java.util.Optional;
import java.util.UUID;

import com.projectbrain.delivery.GitHubAppTokens.InstallationToken;
import com.projectbrain.delivery.GitHubClient.ChangedFile;
import com.projectbrain.delivery.GitHubClient.RepoRef;
import com.projectbrain.delivery.api.QaChanges;
import com.projectbrain.identity.api.CurrentUserProvider;
import com.projectbrain.organization.api.OrgTx;
import com.projectbrain.quality.api.RoundView;
import com.projectbrain.quality.api.Testing;
import com.projectbrain.shared.web.ConflictException;
import org.springframework.stereotype.Component;

/**
 * Looks at what changed on the branch since a QA run began. It runs however the run ended, and again before testing
 * passes if that did not happen. GitHub is asked outside any transaction.
 */
@Component
class QaChangeCheck implements QaChanges {

	private static final int LISTED = 10;

	private final OrgTx orgTx;

	private final WorkerStore store;

	private final PullRequestStore pullRequests;

	private final GitHubAppTokens tokens;

	private final GitHubClient github;

	private final Testing testing;

	private final CurrentUserProvider currentUser;

	QaChangeCheck(OrgTx orgTx, WorkerStore store, PullRequestStore pullRequests, GitHubAppTokens tokens,
			GitHubClient github, Testing testing, CurrentUserProvider currentUser) {
		this.orgTx = orgTx;
		this.store = store;
		this.pullRequests = pullRequests;
		this.tokens = tokens;
		this.github = github;
		this.testing = testing;
		this.currentUser = currentUser;
	}

	@Override
	public void requireCleared(UUID orgId, UUID taskId) {
		UUID actor = currentUser.get().id();
		Optional<Finding> found;
		try {
			found = inspect(orgId, taskId, actor, null);
		}
		catch (GitHubException ex) {
			throw new ConflictException("Could not check what the QA agent changed. Try again.");
		}
		found.ifPresent(finding -> {
			apply(orgId, actor, finding, "Files other than tests changed since the QA run began: ", false);
			if (!finding.clean()) {
				throw new ConflictException(
						"Files other than tests changed since the QA run began. The testing round was failed.");
			}
		});
	}

	/** Empty when nothing waits to be checked. Without a head, the branch's current one is read. */
	Optional<Finding> inspect(UUID orgId, UUID taskId, UUID actor, String knownHead) {
		record Waiting(RoundView round, Optional<WorkerStore.Target> target) {
		}
		Optional<Waiting> waiting = orgTx.withOrgContext(actor, orgId, () -> testing.open(orgId, taskId)
			.filter(round -> round.qaBaseSha() != null)
			.map(round -> new Waiting(round, store.target(orgId, taskId))));
		if (waiting.isEmpty()) {
			return Optional.empty();
		}
		WorkerStore.Target target = waiting.get().target().orElseThrow(() -> new GitHubException(0, "NOT_FOUND"));
		RoundView round = waiting.get().round();
		InstallationToken token = tokens.installationToken(target.installationId(), target.repoId(),
				CodingRunService.SPRING_PERMISSIONS);
		RepoRef ref = new RepoRef(target.owner(), target.name());
		String head = knownHead != null ? knownHead : github.branchHead(token, ref, target.branch());
		List<ChangedFile> changed = List.of();
		if (!head.equals(round.qaBaseSha())) {
			try {
				changed = github.compare(token, ref, round.qaBaseSha(), head);
			}
			catch (GitHubException ex) {
				if (!"TOO_LARGE".equals(ex.code())) {
					throw ex;
				}
				return Optional.of(new Finding(taskId, round.id(), head, List.of("too many files to check")));
			}
		}
		List<String> product = changed.stream()
			.map(ChangedFile::path)
			.filter(path -> !QaPaths.isTestPath(path))
			.distinct()
			.toList();
		return Optional.of(new Finding(taskId, round.id(), head, product));
	}

	/**
	 * Fails the round when more than tests changed. Otherwise marks the changes checked, moving the tested commit to the
	 * head when asked to.
	 */
	void apply(UUID orgId, UUID actor, Finding finding, String failure, boolean moveTestedCommit) {
		orgTx.withOrgContext(actor, orgId, () -> {
			pullRequests.open(orgId, finding.taskId())
				.ifPresent(pr -> pullRequests.updateHead(orgId, pr.id(), finding.head()));
			if (finding.clean()) {
				testing.qaChecked(orgId, finding.roundId(), moveTestedCommit ? finding.head() : null);
			}
			else {
				List<String> named = finding.product().subList(0, Math.min(LISTED, finding.product().size()));
				testing.failByAgent(orgId, finding.roundId(), actor, failure + String.join(", ", named));
			}
			return null;
		});
	}

	/** product lists the changed files that are not tests. */
	record Finding(UUID taskId, UUID roundId, String head, List<String> product) {

		boolean clean() {
			return product.isEmpty();
		}

	}

}
