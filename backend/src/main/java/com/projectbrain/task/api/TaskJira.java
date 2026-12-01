package com.projectbrain.task.api;

import java.util.Optional;
import java.util.Set;
import java.util.UUID;

/** Tasks that came from Jira tickets. Every method must run inside an organization transaction. */
public interface TaskJira {

	/**
	 * A Backlog task with no job role and no contract, created by the current user. With a severity it is a defect,
	 * with no source task.
	 */
	UUID createImported(UUID orgId, UUID projectId, String title, String description, String jiraIssueKey,
			String defectSeverity);

	Set<String> jiraKeys(UUID orgId, UUID projectId);

	Optional<String> jiraKeyOf(UUID orgId, UUID taskId);

}
