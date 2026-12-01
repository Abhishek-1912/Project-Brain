package com.projectbrain.quality.api;

import java.time.OffsetDateTime;
import java.util.Optional;
import java.util.UUID;

/** Releases as other modules see them. Must run inside an organization transaction. */
public interface Releases {

	/** The signed-off release holding the task, if any. */
	Optional<ReleaseRef> signedOffReleaseOf(UUID orgId, UUID taskId);

	/** A release's name, notes and sign-off time, which is null for a draft. Empty when not in the organization. */
	Optional<ReleaseCopy> release(UUID orgId, UUID releaseId);

	record ReleaseCopy(UUID id, UUID projectId, String name, String notes, OffsetDateTime signedOffAt) {
	}

	record ReleaseRef(UUID id, String name) {

		/** Why a released task cannot be reopened, moved or deleted. */
		public String refusal() {
			return "This task is in signed-off release " + name + ". Report a defect instead.";
		}

	}

}
