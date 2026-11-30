package com.projectbrain.task.api;

import java.util.Optional;
import java.util.UUID;

/** Every method must run inside an organization transaction. */
public interface TaskContractReader {

	Optional<TaskContract> current(UUID orgId, UUID taskId);

	Optional<TaskContract> version(UUID orgId, UUID taskId, int version);

}
