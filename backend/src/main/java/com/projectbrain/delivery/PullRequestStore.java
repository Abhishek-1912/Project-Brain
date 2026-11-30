package com.projectbrain.delivery;

import java.util.Optional;
import java.util.UUID;

import com.projectbrain.delivery.api.PullRequestReader;
import org.springframework.jdbc.core.RowMapper;
import org.springframework.jdbc.core.simple.JdbcClient;
import org.springframework.stereotype.Repository;

/** Every method must run inside an organization transaction. */
@Repository
class PullRequestStore implements PullRequestReader {

	private static final String COLUMNS = "id, number, url, state, branch, head_sha, approved_sha";

	private static final RowMapper<TaskPullRequest> ROW = (row, n) -> new TaskPullRequest(
			row.getObject("id", UUID.class), row.getInt("number"), row.getString("url"), row.getString("state"),
			row.getString("branch"), row.getString("head_sha"), row.getString("approved_sha"));

	private final JdbcClient jdbc;

	PullRequestStore(JdbcClient jdbc) {
		this.jdbc = jdbc;
	}

	@Override
	public Optional<TaskPullRequest> forTask(UUID orgId, UUID taskId) {
		return jdbc.sql("SELECT " + COLUMNS + """
				 FROM brain.task_pull_requests
				WHERE organization_id = :orgId AND task_id = :taskId
				ORDER BY (state = 'OPEN') DESC, created_at DESC, id
				LIMIT 1
				""")
			.param("orgId", orgId)
			.param("taskId", taskId)
			.query(ROW)
			.optional();
	}

	Optional<TaskPullRequest> open(UUID orgId, UUID taskId) {
		return jdbc.sql("SELECT " + COLUMNS + """
				 FROM brain.task_pull_requests
				WHERE organization_id = :orgId AND task_id = :taskId AND state = 'OPEN'
				""")
			.param("orgId", orgId)
			.param("taskId", taskId)
			.query(ROW)
			.optional();
	}

	/** How many branches of this repository are this name or this name with a number suffix. */
	int branchesNamed(UUID orgId, UUID repositoryId, String base) {
		return (int) jdbc.sql("""
				SELECT branch FROM brain.task_pull_requests
				WHERE organization_id = :orgId AND repository_id = :repositoryId AND starts_with(branch, :base)
				""")
			.param("orgId", orgId)
			.param("repositoryId", repositoryId)
			.param("base", base)
			.query(String.class)
			.list()
			.stream()
			.filter(branch -> branch.equals(base) || branch.substring(base.length()).matches("-[0-9]+"))
			.count();
	}

	void insert(UUID orgId, UUID projectId, UUID taskId, UUID repositoryId, String branch, int number, String url,
			String headSha) {
		jdbc.sql("""
				INSERT INTO brain.task_pull_requests (id, organization_id, project_id, task_id, repository_id, branch,
				    number, url, state, head_sha)
				VALUES (:id, :orgId, :projectId, :taskId, :repositoryId, :branch, :number, :url, 'OPEN', :head)
				""")
			.param("id", UUID.randomUUID())
			.param("orgId", orgId)
			.param("projectId", projectId)
			.param("taskId", taskId)
			.param("repositoryId", repositoryId)
			.param("branch", branch)
			.param("number", number)
			.param("url", url)
			.param("head", headSha)
			.update();
	}

	void updateHead(UUID orgId, UUID id, String headSha) {
		jdbc.sql("""
				UPDATE brain.task_pull_requests SET head_sha = :head, updated_at = now()
				WHERE organization_id = :orgId AND id = :id
				""")
			.param("head", headSha)
			.param("orgId", orgId)
			.param("id", id)
			.update();
	}

}
