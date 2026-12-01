package com.projectbrain.crm;

import java.math.BigDecimal;
import java.sql.ResultSet;
import java.sql.SQLException;
import java.time.LocalDate;
import java.time.OffsetDateTime;
import java.util.List;
import java.util.Optional;
import java.util.UUID;

import com.projectbrain.crm.CrmViews.FollowUpView;
import com.projectbrain.crm.CrmViews.OpportunityView;
import com.projectbrain.shared.web.NotFoundException;
import org.springframework.jdbc.core.simple.JdbcClient;
import org.springframework.stereotype.Component;

/** Opportunities, follow-ups and the lookups they share. Every method must run inside an organization transaction. */
@Component
class CrmStore {

	private static final String OPPORTUNITY = """
			SELECT id, lead_id, client_id, title, estimated_value, currency, stage, expected_close_date, project_id,
			    created_at, version
			FROM brain.opportunities WHERE organization_id = :orgId
			""";

	private static final String FOLLOW_UP = """
			SELECT id, lead_id, client_id, opportunity_id, kind, summary, happened_at, next_follow_up_on, created_by,
			    created_at
			FROM brain.follow_ups WHERE organization_id = :orgId
			""";

	private final JdbcClient jdbc;

	CrmStore(JdbcClient jdbc) {
		this.jdbc = jdbc;
	}

	void requireLead(UUID orgId, UUID leadId) {
		if (!exists("SELECT EXISTS (SELECT 1 FROM brain.leads WHERE organization_id = :orgId AND id = :id)", orgId,
				leadId)) {
			throw new NotFoundException("Lead not found.");
		}
	}

	void requireClient(UUID orgId, UUID clientId) {
		if (!exists("SELECT EXISTS (SELECT 1 FROM brain.clients WHERE organization_id = :orgId AND id = :id)", orgId,
				clientId)) {
			throw new NotFoundException("Client not found.");
		}
	}

	boolean projectLinkedTo(UUID orgId, UUID clientId, UUID projectId) {
		return jdbc.sql("""
				SELECT EXISTS (SELECT 1 FROM brain.client_projects
				               WHERE organization_id = :orgId AND client_id = :clientId AND project_id = :projectId)
				""")
			.param("orgId", orgId)
			.param("clientId", clientId)
			.param("projectId", projectId)
			.query(Boolean.class)
			.single();
	}

	List<OpportunityView> opportunitiesOfLead(UUID orgId, UUID leadId) {
		return opportunities(" AND lead_id = :ownerId", orgId, leadId);
	}

	List<OpportunityView> opportunitiesOfClient(UUID orgId, UUID clientId) {
		return opportunities(" AND client_id = :ownerId", orgId, clientId);
	}

	Optional<OpportunityView> findOpportunity(UUID orgId, UUID id) {
		return jdbc.sql(OPPORTUNITY + " AND id = :id")
			.param("orgId", orgId)
			.param("id", id)
			.query((row, n) -> opportunity(row))
			.optional();
	}

	Optional<OpportunityView> lockOpportunity(UUID orgId, UUID id) {
		return jdbc.sql(OPPORTUNITY + " AND id = :id FOR UPDATE")
			.param("orgId", orgId)
			.param("id", id)
			.query((row, n) -> opportunity(row))
			.optional();
	}

	void insertOpportunity(UUID orgId, UUID id, UUID leadId, UUID clientId, OpportunityFields fields, UUID by) {
		jdbc.sql("""
				INSERT INTO brain.opportunities (id, organization_id, lead_id, client_id, title, estimated_value, currency,
				    stage, expected_close_date, project_id, created_by)
				VALUES (:id, :orgId, :leadId, :clientId, :title, :value, :currency, :stage, :closeDate, :projectId, :by)
				""")
			.param("id", id)
			.param("orgId", orgId)
			.param("leadId", leadId)
			.param("clientId", clientId)
			.param("title", fields.title())
			.param("value", fields.estimatedValue())
			.param("currency", fields.currency())
			.param("stage", fields.stage())
			.param("closeDate", fields.expectedCloseDate())
			.param("projectId", fields.projectId())
			.param("by", by)
			.update();
	}

	void updateOpportunity(UUID orgId, UUID id, OpportunityFields fields) {
		jdbc.sql("""
				UPDATE brain.opportunities SET title = :title, estimated_value = :value, currency = :currency,
				    stage = :stage, expected_close_date = :closeDate, project_id = :projectId, updated_at = now(),
				    version = version + 1
				WHERE organization_id = :orgId AND id = :id
				""")
			.param("orgId", orgId)
			.param("id", id)
			.param("title", fields.title())
			.param("value", fields.estimatedValue())
			.param("currency", fields.currency())
			.param("stage", fields.stage())
			.param("closeDate", fields.expectedCloseDate())
			.param("projectId", fields.projectId())
			.update();
	}

	List<FollowUpView> followUpsOfLead(UUID orgId, UUID leadId) {
		return followUps(" AND lead_id = :ownerId", orgId, leadId);
	}

	List<FollowUpView> followUpsOfClient(UUID orgId, UUID clientId) {
		return followUps(" AND client_id = :ownerId", orgId, clientId);
	}

	Optional<FollowUpView> findFollowUp(UUID orgId, UUID id) {
		return jdbc.sql(FOLLOW_UP + " AND id = :id")
			.param("orgId", orgId)
			.param("id", id)
			.query((row, n) -> followUp(row))
			.optional();
	}

	void insertFollowUp(UUID orgId, UUID id, UUID leadId, UUID clientId, UUID opportunityId, String kind,
			String summary, OffsetDateTime happenedAt, LocalDate nextFollowUpOn, UUID by) {
		jdbc.sql("""
				INSERT INTO brain.follow_ups (id, organization_id, lead_id, client_id, opportunity_id, kind, summary,
				    happened_at, next_follow_up_on, created_by, created_at)
				VALUES (:id, :orgId, :leadId, :clientId, :opportunityId, :kind, :summary,
				    COALESCE(:happenedAt, clock_timestamp()), :next, :by, clock_timestamp())
				""")
			.param("id", id)
			.param("orgId", orgId)
			.param("leadId", leadId)
			.param("clientId", clientId)
			.param("opportunityId", opportunityId)
			.param("kind", kind)
			.param("summary", summary)
			.param("happenedAt", happenedAt)
			.param("next", nextFollowUpOn)
			.param("by", by)
			.update();
	}

	/** Moves a converted lead's opportunities and follow-ups to its client. */
	void moveToClient(UUID orgId, UUID leadId, UUID clientId) {
		jdbc.sql("UPDATE brain.opportunities SET lead_id = NULL, client_id = :clientId, updated_at = now(), "
				+ "version = version + 1 WHERE organization_id = :orgId AND lead_id = :leadId")
			.param("orgId", orgId)
			.param("leadId", leadId)
			.param("clientId", clientId)
			.update();
		jdbc.sql("UPDATE brain.follow_ups SET lead_id = NULL, client_id = :clientId "
				+ "WHERE organization_id = :orgId AND lead_id = :leadId")
			.param("orgId", orgId)
			.param("leadId", leadId)
			.param("clientId", clientId)
			.update();
	}

	record OpportunityFields(String title, BigDecimal estimatedValue, String currency, String stage,
			LocalDate expectedCloseDate, UUID projectId) {
	}

	private List<OpportunityView> opportunities(String where, UUID orgId, UUID ownerId) {
		return jdbc.sql(OPPORTUNITY + where + " ORDER BY created_at DESC, id")
			.param("orgId", orgId)
			.param("ownerId", ownerId)
			.query((row, n) -> opportunity(row))
			.list();
	}

	private List<FollowUpView> followUps(String where, UUID orgId, UUID ownerId) {
		return jdbc.sql(FOLLOW_UP + where + " ORDER BY happened_at DESC, created_at DESC, id")
			.param("orgId", orgId)
			.param("ownerId", ownerId)
			.query((row, n) -> followUp(row))
			.list();
	}

	private boolean exists(String sql, UUID orgId, UUID id) {
		return jdbc.sql(sql).param("orgId", orgId).param("id", id).query(Boolean.class).single();
	}

	private static OpportunityView opportunity(ResultSet row) throws SQLException {
		return new OpportunityView(row.getObject("id", UUID.class), row.getObject("lead_id", UUID.class),
				row.getObject("client_id", UUID.class), row.getString("title"), row.getBigDecimal("estimated_value"),
				row.getString("currency"), row.getString("stage"), row.getObject("expected_close_date", LocalDate.class),
				row.getObject("project_id", UUID.class), row.getObject("created_at", OffsetDateTime.class),
				row.getLong("version"));
	}

	private static FollowUpView followUp(ResultSet row) throws SQLException {
		return new FollowUpView(row.getObject("id", UUID.class), row.getObject("lead_id", UUID.class),
				row.getObject("client_id", UUID.class), row.getObject("opportunity_id", UUID.class),
				row.getString("kind"), row.getString("summary"), row.getObject("happened_at", OffsetDateTime.class),
				row.getObject("next_follow_up_on", LocalDate.class), row.getObject("created_by", UUID.class),
				row.getObject("created_at", OffsetDateTime.class));
	}

}
