package com.projectbrain.plans;

import java.time.YearMonth;
import java.time.ZoneId;
import java.util.UUID;

import com.projectbrain.plans.api.PlanLimits.Limit;
import org.springframework.jdbc.core.simple.JdbcClient;
import org.springframework.stereotype.Component;

/**
 * What an organization has used, counted with read-only SQL straight from the tables that hold it (ADR 0012 records why
 * this reads other modules' tables instead of asking each for a count). Must run inside an organization transaction.
 */
@Component
class PlanUsageQueries {

	static final long BYTES_PER_MB = 1_048_576L;

	private static final ZoneId INDIA = ZoneId.of("Asia/Kolkata");

	private final JdbcClient jdbc;

	PlanUsageQueries(JdbcClient jdbc) {
		this.jdbc = jdbc;
	}

	long used(UUID orgId, Limit limit) {
		return switch (limit) {
			case MEMBERS -> members(orgId);
			case PROJECTS -> projects(orgId);
			case AGENT_RUNS -> agentRunsThisMonth(orgId);
			case INTEGRATIONS -> integrations(orgId);
			case CODING_RUNS -> codingRunsAtOnce(orgId);
		};
	}

	/** Members plus invites that are pending: not accepted, not cancelled and not expired. */
	long members(UUID orgId) {
		return count("""
				SELECT (SELECT count(*) FROM brain.organization_members WHERE organization_id = :orgId)
				     + (SELECT count(*) FROM brain.organization_invites WHERE organization_id = :orgId
				        AND accepted_at IS NULL AND cancelled_at IS NULL AND expires_at > now())
				""", orgId);
	}

	/** Active projects; archived ones do not count. */
	long projects(UUID orgId) {
		return count("SELECT count(*) FROM brain.projects WHERE organization_id = :orgId AND status = 'ACTIVE'", orgId);
	}

	/** Agent runs (including QA runs and coding runs) created in the current India calendar month. */
	long agentRunsThisMonth(UUID orgId) {
		return jdbc.sql("""
				SELECT count(*) FROM brain.ai_runs
				WHERE organization_id = :orgId AND run_type = 'AGENT' AND created_at >= :monthStart
				""")
			.param("orgId", orgId)
			.param("monthStart", YearMonth.now(INDIA).atDay(1).atStartOfDay(INDIA).toOffsetDateTime())
			.query(Long.class)
			.single();
	}

	/** A Jira connection counts 1, and every project linked to a GitHub repository counts 1. */
	long integrations(UUID orgId) {
		return count("""
				SELECT (SELECT count(*) FROM brain.jira_connections WHERE organization_id = :orgId)
				     + (SELECT count(*) FROM brain.project_repositories WHERE organization_id = :orgId)
				""", orgId);
	}

	/** Coding runs (runs with a worker ticket) that are queued or running. */
	long codingRunsAtOnce(UUID orgId) {
		return count("""
				SELECT count(*) FROM brain.ai_runs r
				WHERE r.organization_id = :orgId AND r.status IN ('QUEUED', 'RUNNING')
				  AND EXISTS (SELECT 1 FROM brain.worker_tickets t
				              WHERE t.organization_id = r.organization_id AND t.ai_run_id = r.id)
				""", orgId);
	}

	long storageBytes(UUID orgId) {
		return count("""
				SELECT COALESCE((SELECT sum(size_bytes) FROM brain.requirement_documents WHERE organization_id = :orgId), 0)
				     + COALESCE((SELECT sum(size_bytes) FROM brain.requirement_document_versions
				                 WHERE organization_id = :orgId), 0)
				""", orgId);
	}

	private long count(String sql, UUID orgId) {
		return jdbc.sql(sql).param("orgId", orgId).query(Long.class).single();
	}

}
