package com.projectbrain.delivery.api;

import java.util.Optional;
import java.util.UUID;

public interface RepositoryReader {

	record LinkedRepository(UUID id, String owner, String name, long repoId, long installationId,
			String defaultBranch) {
	}

	/** Must run inside OrgTx.inOrg for the same organization. */
	Optional<LinkedRepository> find(UUID orgId, UUID projectId);

}
