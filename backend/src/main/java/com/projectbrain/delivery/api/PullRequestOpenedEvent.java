package com.projectbrain.delivery.api;

import java.util.UUID;

/** Published after a coding run opened a task's pull request. */
public record PullRequestOpenedEvent(UUID orgId, UUID taskId, int number, String url) {
}
