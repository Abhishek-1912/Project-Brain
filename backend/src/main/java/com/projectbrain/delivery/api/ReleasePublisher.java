package com.projectbrain.delivery.api;

import java.util.UUID;

/**
 * Publishes a signed-off release to the project's GitHub repository. Each method manages its own transactions, calls
 * GitHub outside them, and checks that the current user can view the project's organization.
 */
public interface ReleasePublisher {

	/** The commit the default branch points at now. */
	String defaultBranchHead(UUID orgId, UUID projectId);

	/** Tags the commit and creates the GitHub release, or reuses both. Returns the release's page. */
	String publish(UUID orgId, UUID projectId, String tag, String name, String notes, String sha);

	/** The message is safe to store and show: it never holds a token or GitHub's own text. */
	class PublishException extends RuntimeException {

		public PublishException(String message) {
			super(message);
		}

	}

}
