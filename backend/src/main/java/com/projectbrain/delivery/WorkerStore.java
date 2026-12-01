package com.projectbrain.delivery;

import java.util.Optional;
import java.util.UUID;

import org.springframework.jdbc.core.simple.JdbcClient;
import org.springframework.stereotype.Repository;

/** Every method must run inside an organization transaction. */
@Repository
class WorkerStore {

	record Target(String owner, String name, long repoId, long installationId, String branch) {
	}

	private final JdbcClient jdbc;

	WorkerStore(JdbcClient jdbc) {
		this.jdbc = jdbc;
	}

	/** mode is DEVELOP or QA. */
	record RunInfo(UUID taskId, String handle, String mode, UUID requestedBy) {
	}

	Optional<RunInfo> run(UUID orgId, UUID runId) {
		return jdbc.sql("SELECT task_id, worker_handle, run_mode, requested_by FROM brain.ai_runs "
				+ "WHERE organization_id = :orgId AND id = :id")
			.param("orgId", orgId)
			.param("id", runId)
			.query((row, n) -> new RunInfo(row.getObject("task_id", UUID.class), row.getString("worker_handle"),
					row.getString("run_mode"), row.getObject("requested_by", UUID.class)))
			.optional();
	}

	boolean hasTicket(UUID orgId, UUID runId) {
		return jdbc.sql("""
				SELECT EXISTS (SELECT 1 FROM brain.worker_tickets WHERE organization_id = :orgId AND ai_run_id = :id)
				""")
			.param("orgId", orgId)
			.param("id", runId)
			.query(Boolean.class)
			.single();
	}

	/** The repository and branch of the task's open pull request. */
	Optional<Target> target(UUID orgId, UUID taskId) {
		return jdbc.sql("""
				SELECT r.github_owner, r.github_repo, r.github_repo_id, r.installation_id, p.branch
				FROM brain.task_pull_requests p
				JOIN brain.project_repositories r ON r.organization_id = p.organization_id AND r.id = p.repository_id
				WHERE p.organization_id = :orgId AND p.task_id = :taskId AND p.state = 'OPEN'
				""")
			.param("orgId", orgId)
			.param("taskId", taskId)
			.query((row, n) -> new Target(row.getString("github_owner"), row.getString("github_repo"),
					row.getLong("github_repo_id"), row.getLong("installation_id"), row.getString("branch")))
			.optional();
	}

}
