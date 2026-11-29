package com.projectbrain.requirement.api;

import java.util.Collection;
import java.util.UUID;

public interface StoryLinks {

	/**
	 * True when every id is a story of this project that has been approved, including ones turned into tasks. Must run
	 * inside an organization transaction.
	 */
	boolean allApproved(UUID orgId, UUID projectId, Collection<UUID> storyIds);

}
