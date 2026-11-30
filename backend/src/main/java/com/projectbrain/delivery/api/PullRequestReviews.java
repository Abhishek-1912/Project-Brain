package com.projectbrain.delivery.api;

import java.util.Optional;
import java.util.UUID;

/** How reviews in Project Brain reach the task's pull request on GitHub. */
public interface PullRequestReviews {

	/** The open pull request's current head commit on GitHub, or empty when the task has no open pull request. */
	Optional<String> liveHead(UUID orgId, UUID taskId);

	/** Must run inside the approval's transaction. */
	void recordApproval(UUID orgId, UUID taskId, String sha);

	/** After the approval is saved: marks the commit approved on GitHub. A GitHub failure is only logged. */
	void publishApproval(UUID orgId, UUID taskId, String sha);

	/**
	 * After a rejection is saved: posts the comment on the pull request and sets it back to draft. Returns a warning for
	 * the reviewer when GitHub could not be told. Empty when the task has no open pull request or all went well.
	 */
	Optional<String> publishRejection(UUID orgId, UUID taskId, String reviewerName, String comment);

	/** New commits arrived after approval: the approval stops counting and the task goes back to review. */
	void markStale(UUID orgId, UUID taskId);

}
