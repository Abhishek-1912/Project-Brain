package com.projectbrain.delivery;

import java.util.List;

import com.projectbrain.delivery.GitHubAppTokens.InstallationToken;

/** The GitHub calls Project Brain makes. Every call uses a short-lived installation token. */
interface GitHubClient {

	record RepoRef(String owner, String name) {
	}

	record RepoInfo(long id, String defaultBranch, boolean isPrivate) {
	}

	record PullRequest(int number, String url, String state, boolean merged, boolean draft, String headSha,
			String mergeCommitSha, String nodeId) {
	}

	record ChangedFile(String path, String status, int additions, int deletions) {
	}

	record WorkflowRun(long id, String status) {
	}

	enum TagResult {
		CREATED, EXISTED
	}

	RepoInfo repo(InstallationToken token, String owner, String name);

	String createBranchWithEmptyCommit(InstallationToken token, RepoRef repo, String fromBranch, String newBranch,
			String message);

	PullRequest openDraftPullRequest(InstallationToken token, RepoRef repo, String head, String base, String title,
			String body);

	PullRequest pullRequest(InstallationToken token, RepoRef repo, int number);

	void markReadyForReview(InstallationToken token, RepoRef repo, int number);

	void convertToDraft(InstallationToken token, RepoRef repo, int number);

	void comment(InstallationToken token, RepoRef repo, int number, String body);

	void setCommitStatus(InstallationToken token, RepoRef repo, String sha, String state, String context,
			String description);

	/** At most 300 files. */
	List<ChangedFile> changedFiles(InstallationToken token, RepoRef repo, int number);

	String branchHead(InstallationToken token, RepoRef repo, String branch);

	/** The open pull request whose head is this branch of the same repository, if any. */
	java.util.Optional<PullRequest> findOpenPullRequest(InstallationToken token, RepoRef repo, String branch);

	/** Ends a token before it expires. */
	void revokeToken(InstallationToken token);

	void dispatchWorkflow(InstallationToken token, RepoRef repo, String workflowFile, String ref,
			java.util.Map<String, String> inputs);

	/** The newest of the last 50 dispatched runs of the workflow with this title. */
	java.util.Optional<WorkflowRun> findWorkflowRun(InstallationToken token, RepoRef repo, String workflowFile,
			String title);

	void cancelWorkflowRun(InstallationToken token, RepoRef repo, long runId);

	/**
	 * Files changed between two commits, a renamed file under both names. Throws TOO_LARGE when GitHub cannot list them
	 * all (300 or more).
	 */
	List<ChangedFile> compare(InstallationToken token, RepoRef repo, String baseSha, String headSha);

	/** A lightweight tag. A tag already at this commit is EXISTED; one at another commit throws CONFLICT. */
	TagResult createTag(InstallationToken token, RepoRef repo, String tag, String sha);

	/** The release's page; an existing release for the tag is reused. */
	String createRelease(InstallationToken token, RepoRef repo, String tag, String name, String body);

}
