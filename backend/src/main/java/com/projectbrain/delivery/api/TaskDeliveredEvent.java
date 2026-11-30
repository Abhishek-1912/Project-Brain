package com.projectbrain.delivery.api;

import java.util.UUID;

/** Published after a task's pull request was merged and the task became Done. */
public record TaskDeliveredEvent(UUID orgId, UUID taskId) {
}
