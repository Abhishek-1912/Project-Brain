package com.projectbrain.quality;

import java.sql.ResultSet;
import java.sql.SQLException;
import java.sql.Types;
import java.time.OffsetDateTime;
import java.util.Collection;
import java.util.HashSet;
import java.util.List;
import java.util.Optional;
import java.util.Set;
import java.util.UUID;

import org.springframework.jdbc.core.simple.JdbcClient;
import org.springframework.stereotype.Component;

/** Releases and their items. Every method must run inside an organization transaction. */
@Component
class ReleaseStore {

	private static final String SELECT = """
			SELECT r.id, r.project_id, r.name, r.status, r.notes, r.created_by, r.created_at, r.signed_off_by,
			    r.signed_off_at, r.tag_sha, r.git_tag, r.github_release_url, r.github_error, r.version,
			    (SELECT count(*) FROM brain.release_items i
			     WHERE i.organization_id = r.organization_id AND i.release_id = r.id) AS item_count
			FROM brain.releases r WHERE r.organization_id = :orgId
			""";

	private final JdbcClient jdbc;

	ReleaseStore(JdbcClient jdbc) {
		this.jdbc = jdbc;
	}

	List<Release> list(UUID orgId, UUID projectId) {
		return jdbc.sql(SELECT + " AND r.project_id = :projectId ORDER BY r.created_at DESC, r.id")
			.param("orgId", orgId)
			.param("projectId", projectId)
			.query((row, n) -> release(row))
			.list();
	}

	Optional<Release> find(UUID orgId, UUID releaseId) {
		return one(orgId, releaseId, "");
	}

	/** Holds the release until the transaction ends. */
	Optional<Release> lock(UUID orgId, UUID releaseId) {
		return one(orgId, releaseId, " FOR UPDATE OF r");
	}

	void insert(UUID orgId, UUID projectId, UUID releaseId, String name, UUID by) {
		jdbc.sql("""
				INSERT INTO brain.releases (id, organization_id, project_id, name, status, created_by)
				VALUES (:id, :orgId, :projectId, :name, 'DRAFT', :by)
				""")
			.param("id", releaseId)
			.param("orgId", orgId)
			.param("projectId", projectId)
			.param("name", name)
			.param("by", by)
			.update();
	}

	void update(UUID orgId, UUID releaseId, String name, String notes) {
		jdbc.sql("""
				UPDATE brain.releases SET name = :name, notes = :notes, version = version + 1
				WHERE organization_id = :orgId AND id = :id
				""")
			.param("orgId", orgId)
			.param("id", releaseId)
			.param("name", name)
			.param("notes", notes, Types.VARCHAR)
			.update();
	}

	void delete(UUID orgId, UUID releaseId) {
		jdbc.sql("DELETE FROM brain.releases WHERE organization_id = :orgId AND id = :id")
			.param("orgId", orgId)
			.param("id", releaseId)
			.update();
	}

	List<UUID> itemIds(UUID orgId, UUID releaseId) {
		return jdbc.sql("SELECT task_id FROM brain.release_items WHERE organization_id = :orgId AND release_id = :id")
			.param("orgId", orgId)
			.param("id", releaseId)
			.query(UUID.class)
			.list();
	}

	/** Tasks already in any of the project's releases, other than the one given. */
	Set<UUID> releasedElsewhere(UUID orgId, UUID projectId, UUID exceptRelease) {
		return new HashSet<>(jdbc.sql("""
				SELECT i.task_id FROM brain.release_items i
				JOIN brain.releases r ON r.organization_id = i.organization_id AND r.id = i.release_id
				WHERE i.organization_id = :orgId AND r.project_id = :projectId
				  AND (CAST(:except AS uuid) IS NULL OR i.release_id <> :except)
				""")
			.param("orgId", orgId)
			.param("projectId", projectId)
			.param("except", exceptRelease, Types.OTHER)
			.query(UUID.class)
			.list());
	}

	void replaceItems(UUID orgId, UUID releaseId, Collection<UUID> taskIds) {
		jdbc.sql("DELETE FROM brain.release_items WHERE organization_id = :orgId AND release_id = :id")
			.param("orgId", orgId)
			.param("id", releaseId)
			.update();
		for (UUID taskId : taskIds) {
			jdbc.sql("""
					INSERT INTO brain.release_items (organization_id, release_id, task_id) VALUES (:orgId, :id, :taskId)
					""")
				.param("orgId", orgId)
				.param("id", releaseId)
				.param("taskId", taskId)
				.update();
		}
		jdbc.sql("UPDATE brain.releases SET version = version + 1 WHERE organization_id = :orgId AND id = :id")
			.param("orgId", orgId)
			.param("id", releaseId)
			.update();
	}

	void signOff(UUID orgId, UUID releaseId, UUID by, String gitTag, String pendingError) {
		jdbc.sql("""
				UPDATE brain.releases SET status = 'SIGNED_OFF', signed_off_by = :by, signed_off_at = now(),
				    git_tag = :tag, github_error = :error, version = version + 1
				WHERE organization_id = :orgId AND id = :id
				""")
			.param("orgId", orgId)
			.param("id", releaseId)
			.param("by", by)
			.param("tag", gitTag, Types.VARCHAR)
			.param("error", pendingError, Types.VARCHAR)
			.update();
	}

	/** Stores the commit to tag the first time only, and returns the one that is stored. */
	String keepTagSha(UUID orgId, UUID releaseId, String sha) {
		return jdbc.sql("""
				UPDATE brain.releases SET tag_sha = COALESCE(tag_sha, :sha)
				WHERE organization_id = :orgId AND id = :id RETURNING tag_sha
				""")
			.param("orgId", orgId)
			.param("id", releaseId)
			.param("sha", sha)
			.query(String.class)
			.single();
	}

	void published(UUID orgId, UUID releaseId, String url) {
		jdbc.sql("""
				UPDATE brain.releases SET github_release_url = :url, github_error = NULL
				WHERE organization_id = :orgId AND id = :id
				""")
			.param("orgId", orgId)
			.param("id", releaseId)
			.param("url", url)
			.update();
	}

	void publishFailed(UUID orgId, UUID releaseId, String error) {
		jdbc.sql("UPDATE brain.releases SET github_error = :error WHERE organization_id = :orgId AND id = :id")
			.param("orgId", orgId)
			.param("id", releaseId)
			.param("error", error)
			.update();
	}

	private Optional<Release> one(UUID orgId, UUID releaseId, String lock) {
		return jdbc.sql(SELECT + " AND r.id = :id" + lock)
			.param("orgId", orgId)
			.param("id", releaseId)
			.query((row, n) -> release(row))
			.optional();
	}

	private static Release release(ResultSet row) throws SQLException {
		return new Release(row.getObject("id", UUID.class), row.getObject("project_id", UUID.class),
				row.getString("name"), row.getString("status"), row.getString("notes"),
				row.getObject("created_by", UUID.class), row.getObject("created_at", OffsetDateTime.class),
				row.getObject("signed_off_by", UUID.class), row.getObject("signed_off_at", OffsetDateTime.class),
				row.getString("tag_sha"), row.getString("git_tag"), row.getString("github_release_url"),
				row.getString("github_error"), row.getLong("version"), row.getInt("item_count"));
	}

	record Release(UUID id, UUID projectId, String name, String status, String notes, UUID createdBy,
			OffsetDateTime createdAt, UUID signedOffBy, OffsetDateTime signedOffAt, String tagSha, String gitTag,
			String githubReleaseUrl, String githubError, long version, int itemCount) {

		boolean signedOff() {
			return "SIGNED_OFF".equals(status);
		}

	}

}
