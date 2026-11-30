package com.projectbrain.delivery;

import java.time.Instant;
import java.util.Optional;
import java.util.UUID;

import com.projectbrain.delivery.api.RepositoryReader;
import org.springframework.jdbc.core.simple.JdbcClient;
import org.springframework.stereotype.Repository;

@Repository
class RepositoryStore implements RepositoryReader {

	record Linked(LinkedRepository repository, Instant linkedAt) {
	}

	private final JdbcClient jdbc;

	RepositoryStore(JdbcClient jdbc) {
		this.jdbc = jdbc;
	}

	@Override
	public Optional<LinkedRepository> find(UUID orgId, UUID projectId) {
		return findLinked(orgId, projectId).map(Linked::repository);
	}

	Optional<Linked> findLinked(UUID orgId, UUID projectId) {
		return jdbc.sql("""
				SELECT id, github_owner, github_repo, github_repo_id, installation_id, default_branch, linked_at
				FROM brain.project_repositories WHERE organization_id = :orgId AND project_id = :projectId
				""")
			.param("orgId", orgId)
			.param("projectId", projectId)
			.query((row, n) -> new Linked(new LinkedRepository(row.getObject("id", UUID.class),
					row.getString("github_owner"), row.getString("github_repo"), row.getLong("github_repo_id"),
					row.getLong("installation_id"), row.getString("default_branch")),
					row.getTimestamp("linked_at").toInstant()))
			.optional();
	}

	void save(UUID orgId, UUID projectId, String owner, String name, long repoId, long installationId,
			String defaultBranch, UUID actor) {
		jdbc.sql("""
				INSERT INTO brain.project_repositories (id, organization_id, project_id, github_owner, github_repo,
				    github_repo_id, installation_id, default_branch, linked_by)
				VALUES (:id, :orgId, :projectId, :owner, :name, :repoId, :installationId, :branch, :actor)
				ON CONFLICT (organization_id, project_id) DO UPDATE SET github_owner = EXCLUDED.github_owner,
				    github_repo = EXCLUDED.github_repo, github_repo_id = EXCLUDED.github_repo_id,
				    installation_id = EXCLUDED.installation_id, default_branch = EXCLUDED.default_branch,
				    linked_by = EXCLUDED.linked_by, linked_at = now()
				""")
			.param("id", UUID.randomUUID())
			.param("orgId", orgId)
			.param("projectId", projectId)
			.param("owner", owner)
			.param("name", name)
			.param("repoId", repoId)
			.param("installationId", installationId)
			.param("branch", defaultBranch)
			.param("actor", actor)
			.update();
	}

	void update(UUID orgId, UUID projectId, String owner, String name, long installationId, String defaultBranch) {
		jdbc.sql("""
				UPDATE brain.project_repositories SET github_owner = :owner, github_repo = :name,
				    installation_id = :installationId, default_branch = :branch
				WHERE organization_id = :orgId AND project_id = :projectId
				""")
			.param("orgId", orgId)
			.param("projectId", projectId)
			.param("owner", owner)
			.param("name", name)
			.param("installationId", installationId)
			.param("branch", defaultBranch)
			.update();
	}

	void delete(UUID orgId, UUID projectId) {
		jdbc.sql("DELETE FROM brain.project_repositories WHERE organization_id = :orgId AND project_id = :projectId")
			.param("orgId", orgId)
			.param("projectId", projectId)
			.update();
	}

	/** True when the installation is, or now becomes, this organization's. */
	boolean claimInstallation(long installationId) {
		return jdbc.sql("SELECT brain.claim_github_installation(:installation)")
			.param("installation", installationId)
			.query(Boolean.class)
			.single();
	}

	/** An active agent run on the project whose contract delivers a pull request. */
	boolean hasActiveCodingRun(UUID orgId, UUID projectId) {
		return jdbc.sql("""
				SELECT EXISTS (
				    SELECT 1 FROM brain.ai_runs r
				    JOIN brain.task_contracts c ON c.organization_id = r.organization_id AND c.task_id = r.task_id
				        AND c.version = r.contract_version
				    WHERE r.organization_id = :orgId AND r.project_id = :projectId AND r.run_type = 'AGENT'
				      AND r.status IN ('QUEUED', 'RUNNING') AND c.output_kind = 'CODE_CHANGE'
				)
				""")
			.param("orgId", orgId)
			.param("projectId", projectId)
			.query(Boolean.class)
			.single();
	}

}
