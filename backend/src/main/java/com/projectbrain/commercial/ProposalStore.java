package com.projectbrain.commercial;

import java.sql.ResultSet;
import java.sql.SQLException;
import java.time.LocalDate;
import java.time.OffsetDateTime;
import java.util.List;
import java.util.Optional;
import java.util.UUID;

import org.springframework.jdbc.core.simple.JdbcClient;
import org.springframework.stereotype.Component;
import tools.jackson.core.type.TypeReference;
import tools.jackson.databind.json.JsonMapper;

/** Proposals. Every method must run inside an organization transaction. */
@Component
class ProposalStore {

	private static final JsonMapper JSON = JsonMapper.builder().build();

	private static final String SELECT = """
			SELECT id, opportunity_id, quotation_id, title, scope_summary, deliverables::text AS deliverables,
			    timeline::text AS timeline, technical_approach, status, revised_from_id, sent_at, outcome_at, version
			FROM brain.proposals WHERE organization_id = :orgId
			""";

	private final JdbcClient jdbc;

	ProposalStore(JdbcClient jdbc) {
		this.jdbc = jdbc;
	}

	List<Proposal> list(UUID orgId, UUID opportunityId) {
		return jdbc.sql(SELECT + " AND opportunity_id = :opportunityId ORDER BY created_at DESC LIMIT 200")
			.param("orgId", orgId)
			.param("opportunityId", opportunityId)
			.query((row, n) -> proposal(row))
			.list();
	}

	Optional<Proposal> find(UUID orgId, UUID id) {
		return jdbc.sql(SELECT + " AND id = :id").param("orgId", orgId).param("id", id).query((row, n) -> proposal(row))
			.optional();
	}

	Optional<Proposal> lock(UUID orgId, UUID id) {
		return jdbc.sql(SELECT + " AND id = :id FOR UPDATE")
			.param("orgId", orgId)
			.param("id", id)
			.query((row, n) -> proposal(row))
			.optional();
	}

	boolean hasSent(UUID orgId, UUID opportunityId) {
		return jdbc.sql("""
				SELECT EXISTS (SELECT 1 FROM brain.proposals
				               WHERE organization_id = :orgId AND opportunity_id = :opportunityId AND status = 'SENT')
				""").param("orgId", orgId).param("opportunityId", opportunityId).query(Boolean.class).single();
	}

	void insert(UUID orgId, UUID id, UUID opportunityId, Fields f, UUID revisedFrom, UUID by) {
		jdbc.sql("""
				INSERT INTO brain.proposals (id, organization_id, opportunity_id, quotation_id, title, scope_summary,
				    deliverables, timeline, technical_approach, revised_from_id, created_by)
				VALUES (:id, :orgId, :opportunityId, :quotationId, :title, :scopeSummary, CAST(:deliverables AS jsonb),
				    CAST(:timeline AS jsonb), :technicalApproach, :revisedFrom, :by)
				""")
			.param("id", id)
			.param("orgId", orgId)
			.param("opportunityId", opportunityId)
			.param("quotationId", f.quotationId())
			.param("title", f.title())
			.param("scopeSummary", f.scopeSummary())
			.param("deliverables", JSON.writeValueAsString(f.deliverables()))
			.param("timeline", JSON.writeValueAsString(f.timeline()))
			.param("technicalApproach", f.technicalApproach())
			.param("revisedFrom", revisedFrom)
			.param("by", by)
			.update();
	}

	void update(UUID orgId, UUID id, Fields f) {
		jdbc.sql("""
				UPDATE brain.proposals SET quotation_id = :quotationId, title = :title, scope_summary = :scopeSummary,
				    deliverables = CAST(:deliverables AS jsonb), timeline = CAST(:timeline AS jsonb),
				    technical_approach = :technicalApproach, updated_at = now(), version = version + 1
				WHERE organization_id = :orgId AND id = :id
				""")
			.param("orgId", orgId)
			.param("id", id)
			.param("quotationId", f.quotationId())
			.param("title", f.title())
			.param("scopeSummary", f.scopeSummary())
			.param("deliverables", JSON.writeValueAsString(f.deliverables()))
			.param("timeline", JSON.writeValueAsString(f.timeline()))
			.param("technicalApproach", f.technicalApproach())
			.update();
	}

	void setStatus(UUID orgId, UUID id, String status, UUID by) {
		jdbc.sql("""
				UPDATE brain.proposals SET status = :status,
				    sent_at = CASE WHEN :status = 'SENT' THEN now() ELSE sent_at END,
				    sent_by = CASE WHEN :status = 'SENT' THEN CAST(:by AS uuid) ELSE sent_by END,
				    outcome_at = CASE WHEN :status IN ('ACCEPTED', 'REJECTED') THEN now() ELSE outcome_at END,
				    outcome_by = CASE WHEN :status IN ('ACCEPTED', 'REJECTED') THEN CAST(:by AS uuid) ELSE outcome_by END,
				    updated_at = now(), version = version + 1
				WHERE organization_id = :orgId AND id = :id
				""").param("orgId", orgId).param("id", id).param("status", status).param("by", by).update();
	}

	void delete(UUID orgId, UUID id) {
		jdbc.sql("DELETE FROM brain.proposals WHERE organization_id = :orgId AND id = :id")
			.param("orgId", orgId)
			.param("id", id)
			.update();
	}

	record Proposal(UUID id, UUID opportunityId, UUID quotationId, String title, String scopeSummary,
			List<String> deliverables, List<Phase> timeline, String technicalApproach, String status,
			UUID revisedFromId, OffsetDateTime sentAt, OffsetDateTime outcomeAt, long version) {

		Fields fields() {
			return new Fields(quotationId, title, scopeSummary, deliverables, timeline, technicalApproach);
		}

	}

	record Phase(String name, LocalDate startsOn, LocalDate endsOn, String note) {
	}

	record Fields(UUID quotationId, String title, String scopeSummary, List<String> deliverables, List<Phase> timeline,
			String technicalApproach) {
	}

	private static Proposal proposal(ResultSet row) throws SQLException {
		return new Proposal(row.getObject("id", UUID.class), row.getObject("opportunity_id", UUID.class),
				row.getObject("quotation_id", UUID.class), row.getString("title"), row.getString("scope_summary"),
				JSON.readValue(row.getString("deliverables"), new TypeReference<List<String>>() {
				}), JSON.readValue(row.getString("timeline"), new TypeReference<List<Phase>>() {
				}), row.getString("technical_approach"), row.getString("status"),
				row.getObject("revised_from_id", UUID.class), row.getObject("sent_at", OffsetDateTime.class),
				row.getObject("outcome_at", OffsetDateTime.class), row.getLong("version"));
	}

}
