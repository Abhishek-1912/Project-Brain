package com.projectbrain;

import static org.assertj.core.api.Assertions.assertThat;

import java.sql.Connection;
import java.sql.ResultSet;
import java.sql.Statement;
import java.util.ArrayList;
import java.util.List;
import java.util.UUID;

import com.projectbrain.support.PostgresTestBase;
import org.junit.jupiter.api.Test;

/** V16 runs on databases that already hold the same question in several analyses. */
class StableClarificationMigrationTest extends PostgresTestBase {

	@Test
	void backfillKeepsEveryRowAndMakesTheDecidedCopyLive() throws Exception {
		String url = createBootstrappedDatabase("stable_clarifications");
		migrate(url, "15");
		UUID user = UUID.randomUUID();
		UUID org = UUID.randomUUID();
		UUID project = UUID.randomUUID();
		UUID document = UUID.randomUUID();
		try (Connection connection = adminConnection(url); Statement sql = connection.createStatement()) {
			sql.execute("INSERT INTO brain.profiles (id, email, display_name) VALUES ('" + user + "', 'a@example.test', 'A')");
			sql.execute("INSERT INTO brain.organizations (id, name, slug, created_by) VALUES ('" + org + "', 'O', 'o-v16', '" + user + "')");
			sql.execute("INSERT INTO brain.projects (id, organization_id, name, created_by) VALUES ('" + project + "', '" + org + "', 'P', '" + user + "')");
			sql.execute("INSERT INTO brain.requirement_documents (id, organization_id, project_id, name, media_type, size_bytes, sha256, "
					+ "extracted_text, dummy_data_confirmed, uploaded_by) VALUES ('" + document + "', '" + org + "', '" + project
					+ "', 'a.md', 'text/markdown', 1, '" + "a".repeat(64) + "', 'x', true, '" + user + "')");
			for (int version = 1; version <= 2; version++) {
				UUID run = UUID.randomUUID();
				UUID analysis = UUID.randomUUID();
				sql.execute("INSERT INTO brain.ai_runs (id, organization_id, project_id, document_id, run_type, status, requested_by) VALUES ('"
						+ run + "', '" + org + "', '" + project + "', '" + document + "', 'ANALYSIS', 'SUCCEEDED', '" + user + "')");
				sql.execute("INSERT INTO brain.requirement_analyses (id, organization_id, document_id, analysis_version, ai_run_id, result, created_by) VALUES ('"
						+ analysis + "', '" + org + "', '" + document + "', " + version + ", '" + run + "', '{}', '" + user + "')");
				String decision = version == 1 ? "'ANSWERED', 'PostgreSQL', '" + user + "', now()" : "'OPEN', NULL, NULL, NULL";
				sql.execute("INSERT INTO brain.clarification_questions (id, organization_id, analysis_id, position, question, reason, "
						+ "status, answer, answered_by, answered_at) VALUES (gen_random_uuid(), '" + org + "', '" + analysis
						+ "', 0, 'Which database" + (version == 1 ? "?" : " ??") + "', 'r', " + decision + ")");
			}
		}

		migrate(url, "16");

		List<String> rows = new ArrayList<>();
		try (Connection connection = adminConnection(url); Statement sql = connection.createStatement();
				ResultSet found = sql.executeQuery(
						"SELECT question_key, status, superseded FROM brain.clarification_questions ORDER BY superseded")) {
			while (found.next()) {
				rows.add(found.getString(1) + "|" + found.getString(2) + "|" + found.getBoolean(3));
			}
		}
		assertThat(rows).containsExactly("which database|ANSWERED|false", "which database|OPEN|true");
	}

}
