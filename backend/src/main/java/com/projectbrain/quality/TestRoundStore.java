package com.projectbrain.quality;

import java.sql.ResultSet;
import java.sql.SQLException;
import java.sql.Types;
import java.time.OffsetDateTime;
import java.util.List;
import java.util.Optional;
import java.util.UUID;

import com.projectbrain.quality.api.AutomatedResults;
import com.projectbrain.quality.api.NewCase;
import com.projectbrain.quality.api.RoundView;
import com.projectbrain.quality.api.RoundView.CaseView;
import org.springframework.jdbc.core.simple.JdbcClient;
import org.springframework.stereotype.Component;

/** Rounds and cases. Every method must run inside an organization transaction. */
@Component
class TestRoundStore {

	private static final String ROUND_COLUMNS = """
			id, round_number, status, tested_sha, start_sha, qa_run_id, tests_passed, tests_failed, tests_skipped,
			lint_passed, output_tail, note, signed_off_by, signed_off_at, created_at, version, qa_base_sha
			""";

	private final JdbcClient jdbc;

	TestRoundStore(JdbcClient jdbc) {
		this.jdbc = jdbc;
	}

	List<RoundView> all(UUID orgId, UUID taskId) {
		return jdbc.sql("SELECT " + ROUND_COLUMNS + """
				FROM brain.test_rounds WHERE organization_id = :orgId AND task_id = :taskId ORDER BY round_number DESC
				""")
			.param("orgId", orgId)
			.param("taskId", taskId)
			.query((row, n) -> round(row, orgId))
			.list();
	}

	Optional<RoundView> latest(UUID orgId, UUID taskId) {
		return first(orgId, taskId, "");
	}

	Optional<RoundView> open(UUID orgId, UUID taskId) {
		return first(orgId, taskId, "AND status = 'OPEN'");
	}

	Optional<RoundView> lastPassed(UUID orgId, UUID taskId) {
		return first(orgId, taskId, "AND status = 'PASSED'");
	}

	Optional<RoundView> byId(UUID orgId, UUID roundId) {
		return jdbc.sql("SELECT " + ROUND_COLUMNS + " FROM brain.test_rounds WHERE organization_id = :orgId AND id = :id")
			.param("orgId", orgId)
			.param("id", roundId)
			.query((row, n) -> round(row, orgId))
			.optional();
	}

	/** Locks the open round so concurrent changes wait. */
	Optional<UUID> lockOpen(UUID orgId, UUID taskId) {
		return jdbc.sql("""
				SELECT id FROM brain.test_rounds
				WHERE organization_id = :orgId AND task_id = :taskId AND status = 'OPEN' FOR UPDATE
				""")
			.param("orgId", orgId)
			.param("taskId", taskId)
			.query(UUID.class)
			.optional();
	}

	UUID insertRound(UUID orgId, UUID projectId, UUID taskId, int number, String sha) {
		UUID id = UUID.randomUUID();
		jdbc.sql("""
				INSERT INTO brain.test_rounds (id, organization_id, project_id, task_id, round_number, status, tested_sha,
				    start_sha)
				VALUES (:id, :orgId, :projectId, :taskId, :number, 'OPEN', :sha, :sha)
				""")
			.param("id", id)
			.param("orgId", orgId)
			.param("projectId", projectId)
			.param("taskId", taskId)
			.param("number", number)
			.param("sha", sha, Types.VARCHAR)
			.update();
		return id;
	}

	int nextNumber(UUID orgId, UUID taskId) {
		return jdbc.sql("""
				SELECT COALESCE(max(round_number), 0) + 1 FROM brain.test_rounds
				WHERE organization_id = :orgId AND task_id = :taskId
				""")
			.param("orgId", orgId)
			.param("taskId", taskId)
			.query(Integer.class)
			.single();
	}

	void copyCases(UUID orgId, UUID fromRound, UUID toRound) {
		jdbc.sql("""
				INSERT INTO brain.test_cases (id, organization_id, round_id, position, title, steps, expected_result,
				    result, source, updated_by)
				SELECT gen_random_uuid(), organization_id, :toRound, position, title, steps, expected_result, 'PENDING',
				    source, updated_by
				FROM brain.test_cases WHERE organization_id = :orgId AND round_id = :fromRound
				""")
			.param("orgId", orgId)
			.param("fromRound", fromRound)
			.param("toRound", toRound)
			.update();
	}

	/** Bumps the round's version; with an expected version, returns false when it no longer matches. */
	boolean touch(UUID orgId, UUID roundId, Long expectedVersion) {
		return jdbc.sql("""
				UPDATE brain.test_rounds SET version = version + 1, updated_at = now()
				WHERE organization_id = :orgId AND id = :id AND (CAST(:expected AS bigint) IS NULL OR version = :expected)
				""")
			.param("orgId", orgId)
			.param("id", roundId)
			.param("expected", expectedVersion, Types.BIGINT)
			.update() == 1;
	}

	void setStatus(UUID orgId, UUID roundId, String status, String testedSha, String note, UUID signedOffBy) {
		jdbc.sql("""
				UPDATE brain.test_rounds
				SET status = :status, tested_sha = COALESCE(:sha, tested_sha), note = :note, signed_off_by = :by,
				    signed_off_at = CASE WHEN :status IN ('PASSED', 'FAILED') THEN now() END, updated_at = now(),
				    version = version + 1
				WHERE organization_id = :orgId AND id = :id
				""")
			.param("orgId", orgId)
			.param("id", roundId)
			.param("status", status)
			.param("sha", testedSha, Types.VARCHAR)
			.param("note", note, Types.VARCHAR)
			.param("by", signedOffBy, Types.OTHER)
			.update();
	}

	void linkQaRun(UUID orgId, UUID roundId, UUID runId) {
		jdbc.sql("UPDATE brain.test_rounds SET qa_run_id = :runId, updated_at = now(), version = version + 1 "
				+ "WHERE organization_id = :orgId AND id = :id")
			.param("orgId", orgId)
			.param("id", roundId)
			.param("runId", runId)
			.update();
	}

	/** Setting or clearing what awaits a check is bookkeeping, so the round's version stays. */
	void setQaBase(UUID orgId, UUID roundId, String sha) {
		jdbc.sql("UPDATE brain.test_rounds SET qa_base_sha = :sha, updated_at = now() "
				+ "WHERE organization_id = :orgId AND id = :id")
			.param("orgId", orgId)
			.param("id", roundId)
			.param("sha", sha, Types.VARCHAR)
			.update();
	}

	void setTestedSha(UUID orgId, UUID roundId, String sha) {
		jdbc.sql("""
				UPDATE brain.test_rounds SET tested_sha = :sha, updated_at = now(), version = version + 1
				WHERE organization_id = :orgId AND id = :id
				""")
			.param("orgId", orgId)
			.param("id", roundId)
			.param("sha", sha)
			.update();
	}

	void setQaResult(UUID orgId, UUID roundId, UUID runId, String sha, AutomatedResults results) {
		jdbc.sql("""
				UPDATE brain.test_rounds
				SET qa_run_id = :runId, tested_sha = COALESCE(:sha, tested_sha), tests_passed = :passed,
				    tests_failed = :failed, tests_skipped = :skipped, lint_passed = :lint, output_tail = :tail,
				    updated_at = now(), version = version + 1
				WHERE organization_id = :orgId AND id = :id
				""")
			.param("orgId", orgId)
			.param("id", roundId)
			.param("runId", runId)
			.param("sha", sha, Types.VARCHAR)
			.param("passed", results.testsPassed(), Types.INTEGER)
			.param("failed", results.testsFailed(), Types.INTEGER)
			.param("skipped", results.testsSkipped(), Types.INTEGER)
			.param("lint", results.lintPassed(), Types.BOOLEAN)
			.param("tail", results.outputTail(), Types.VARCHAR)
			.update();
	}

	List<CaseView> cases(UUID orgId, UUID roundId) {
		return jdbc.sql("""
				SELECT id, position, title, steps, expected_result, result, result_note, source, updated_by, updated_at
				FROM brain.test_cases WHERE organization_id = :orgId AND round_id = :roundId ORDER BY position, id
				""")
			.param("orgId", orgId)
			.param("roundId", roundId)
			.query((row, n) -> new CaseView(row.getObject("id", UUID.class), row.getInt("position"),
					row.getString("title"), row.getString("steps"), row.getString("expected_result"),
					row.getString("result"), row.getString("result_note"), row.getString("source"),
					row.getObject("updated_by", UUID.class), row.getObject("updated_at", OffsetDateTime.class)))
			.list();
	}

	void insertCase(UUID orgId, UUID roundId, int position, String title, String steps, String expected,
			String source, UUID by) {
		jdbc.sql("""
				INSERT INTO brain.test_cases (id, organization_id, round_id, position, title, steps, expected_result,
				    source, updated_by)
				VALUES (:id, :orgId, :roundId, :position, :title, :steps, :expected, :source, :by)
				""")
			.param("id", UUID.randomUUID())
			.param("orgId", orgId)
			.param("roundId", roundId)
			.param("position", position)
			.param("title", title)
			.param("steps", steps, Types.VARCHAR)
			.param("expected", expected, Types.VARCHAR)
			.param("source", source)
			.param("by", by, Types.OTHER)
			.update();
	}

	void updateCase(UUID orgId, UUID caseId, String title, String steps, String expected, UUID by) {
		jdbc.sql("""
				UPDATE brain.test_cases SET title = :title, steps = :steps, expected_result = :expected, updated_by = :by,
				    updated_at = now()
				WHERE organization_id = :orgId AND id = :id
				""")
			.param("orgId", orgId)
			.param("id", caseId)
			.param("title", title)
			.param("steps", steps, Types.VARCHAR)
			.param("expected", expected, Types.VARCHAR)
			.param("by", by)
			.update();
	}

	void setPosition(UUID orgId, UUID caseId, int position) {
		jdbc.sql("UPDATE brain.test_cases SET position = :position WHERE organization_id = :orgId AND id = :id")
			.param("orgId", orgId)
			.param("id", caseId)
			.param("position", position)
			.update();
	}

	void setResult(UUID orgId, UUID caseId, String result, String note, UUID by) {
		jdbc.sql("""
				UPDATE brain.test_cases SET result = :result, result_note = :note, updated_by = :by, updated_at = now()
				WHERE organization_id = :orgId AND id = :id
				""")
			.param("orgId", orgId)
			.param("id", caseId)
			.param("result", result)
			.param("note", note, Types.VARCHAR)
			.param("by", by)
			.update();
	}

	void deleteCase(UUID orgId, UUID caseId) {
		jdbc.sql("DELETE FROM brain.test_cases WHERE organization_id = :orgId AND id = :id")
			.param("orgId", orgId)
			.param("id", caseId)
			.update();
	}

	void deleteAgentCases(UUID orgId, UUID roundId) {
		jdbc.sql("DELETE FROM brain.test_cases WHERE organization_id = :orgId AND round_id = :roundId AND source = 'AGENT'")
			.param("orgId", orgId)
			.param("roundId", roundId)
			.update();
	}

	void addAgentCases(UUID orgId, UUID roundId, List<NewCase> cases) {
		int position = cases(orgId, roundId).size();
		for (NewCase item : cases) {
			insertCase(orgId, roundId, position++, item.title(), item.steps(), item.expectedResult(), "AGENT", null);
		}
	}

	private Optional<RoundView> first(UUID orgId, UUID taskId, String condition) {
		return jdbc.sql("SELECT " + ROUND_COLUMNS + " FROM brain.test_rounds WHERE organization_id = :orgId "
				+ "AND task_id = :taskId " + condition + " ORDER BY round_number DESC LIMIT 1")
			.param("orgId", orgId)
			.param("taskId", taskId)
			.query((row, n) -> round(row, orgId))
			.optional();
	}

	private RoundView round(ResultSet row, UUID orgId) throws SQLException {
		UUID id = row.getObject("id", UUID.class);
		return new RoundView(id, row.getInt("round_number"), row.getString("status"), row.getString("tested_sha"),
				row.getString("start_sha"), row.getObject("qa_run_id", UUID.class), row.getString("qa_base_sha"),
				integer(row, "tests_passed"),
				integer(row, "tests_failed"), integer(row, "tests_skipped"),
				(Boolean) row.getObject("lint_passed"), row.getString("output_tail"), row.getString("note"),
				row.getObject("signed_off_by", UUID.class), row.getObject("signed_off_at", OffsetDateTime.class),
				row.getObject("created_at", OffsetDateTime.class), row.getLong("version"), cases(orgId, id));
	}

	private static Integer integer(ResultSet row, String column) throws SQLException {
		int value = row.getInt(column);
		return row.wasNull() ? null : value;
	}

}
