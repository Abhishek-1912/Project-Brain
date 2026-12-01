package com.projectbrain.quality.api;

import java.util.Optional;
import java.util.UUID;

/** Releases as other modules see them. Must run inside an organization transaction. */
public interface Releases {

	/** The signed-off release holding the task, if any. */
	Optional<ReleaseRef> signedOffReleaseOf(UUID orgId, UUID taskId);

	record ReleaseRef(UUID id, String name) {

		/** Why a released task cannot be reopened, moved or deleted. */
		public String refusal() {
			return "This task is in signed-off release " + name + ". Report a defect instead.";
		}

	}

}
