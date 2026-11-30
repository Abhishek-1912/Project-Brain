package com.projectbrain.delivery;

import java.sql.Types;
import java.time.Instant;
import java.util.Optional;
import java.util.UUID;

import org.springframework.jdbc.core.simple.JdbcClient;
import org.springframework.stereotype.Repository;

/** Every method must run inside an organization transaction. */
@Repository
class JiraStore {

	record Connection(String siteUrl, String accountEmail, Instant connectedAt) {
	}

	record Sync(String lastError, Instant prLinkedAt, Instant doneSyncedAt) {
	}

	private final JdbcClient jdbc;

	JiraStore(JdbcClient jdbc) {
		this.jdbc = jdbc;
	}

	Optional<Connection> connection(UUID orgId) {
		return jdbc.sql("""
				SELECT site_url, account_email, connected_at FROM brain.jira_connections WHERE organization_id = :orgId
				""")
			.param("orgId", orgId)
			.query((row, n) -> new Connection(row.getString("site_url"), row.getString("account_email"),
					row.getTimestamp("connected_at").toInstant()))
			.optional();
	}

	Optional<TokenCipher.Sealed> token(UUID orgId) {
		return jdbc.sql("SELECT ciphertext, nonce FROM brain.jira_token(:orgId)")
			.param("orgId", orgId)
			.query((row, n) -> new TokenCipher.Sealed(row.getBytes("ciphertext"), row.getBytes("nonce")))
			.optional();
	}

	void saveConnection(UUID orgId, String siteUrl, String email, TokenCipher.Sealed token, UUID actor) {
		jdbc.sql("DELETE FROM brain.jira_connections WHERE organization_id = :orgId").param("orgId", orgId).update();
		jdbc.sql("""
				INSERT INTO brain.jira_connections (organization_id, site_url, account_email, token_ciphertext,
				    token_nonce, connected_by)
				VALUES (:orgId, :site, :email, :ciphertext, :nonce, :actor)
				""")
			.param("orgId", orgId)
			.param("site", siteUrl)
			.param("email", email)
			.param("ciphertext", token.ciphertext())
			.param("nonce", token.nonce())
			.param("actor", actor)
			.update();
	}

	boolean deleteConnection(UUID orgId) {
		return jdbc.sql("DELETE FROM brain.jira_connections WHERE organization_id = :orgId")
			.param("orgId", orgId)
			.update() == 1;
	}

	Optional<String> projectKey(UUID orgId, UUID projectId) {
		return jdbc.sql("""
				SELECT jira_project_key FROM brain.project_jira_links
				WHERE organization_id = :orgId AND project_id = :projectId
				""")
			.param("orgId", orgId)
			.param("projectId", projectId)
			.query(String.class)
			.optional();
	}

	void linkProject(UUID orgId, UUID projectId, String key, UUID actor) {
		jdbc.sql("""
				INSERT INTO brain.project_jira_links (organization_id, project_id, jira_project_key, linked_by)
				VALUES (:orgId, :projectId, :key, :actor)
				ON CONFLICT (organization_id, project_id) DO UPDATE SET jira_project_key = EXCLUDED.jira_project_key,
				    linked_by = EXCLUDED.linked_by, linked_at = now()
				""")
			.param("orgId", orgId)
			.param("projectId", projectId)
			.param("key", key)
			.param("actor", actor)
			.update();
	}

	Optional<Sync> sync(UUID orgId, UUID taskId) {
		return jdbc.sql("""
				SELECT last_error, pr_linked_at, done_synced_at FROM brain.task_jira_sync
				WHERE organization_id = :orgId AND task_id = :taskId
				""")
			.param("orgId", orgId)
			.param("taskId", taskId)
			.query((row, n) -> new Sync(row.getString("last_error"), instant(row.getTimestamp("pr_linked_at")),
					instant(row.getTimestamp("done_synced_at"))))
			.optional();
	}

	/** Records one sync attempt: what succeeded, and the error or warning to show, if any. */
	void recordSync(UUID orgId, UUID taskId, boolean prLinked, boolean doneSynced, String error) {
		jdbc.sql("""
				INSERT INTO brain.task_jira_sync (organization_id, task_id, last_error, last_attempt_at, pr_linked_at,
				    done_synced_at)
				VALUES (:orgId, :taskId, :error, now(), CASE WHEN :pr THEN now() END, CASE WHEN :done THEN now() END)
				ON CONFLICT (organization_id, task_id) DO UPDATE SET last_error = EXCLUDED.last_error,
				    last_attempt_at = now(),
				    pr_linked_at = COALESCE(brain.task_jira_sync.pr_linked_at, EXCLUDED.pr_linked_at),
				    done_synced_at = COALESCE(brain.task_jira_sync.done_synced_at, EXCLUDED.done_synced_at)
				""")
			.param("orgId", orgId)
			.param("taskId", taskId)
			.param("error", error, Types.VARCHAR)
			.param("pr", prLinked)
			.param("done", doneSynced)
			.update();
	}

	private static Instant instant(java.sql.Timestamp value) {
		return value == null ? null : value.toInstant();
	}

}
