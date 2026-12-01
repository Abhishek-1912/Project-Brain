package com.projectbrain.crm;

import java.sql.ResultSet;
import java.sql.SQLException;
import java.time.LocalDate;
import java.time.OffsetDateTime;
import java.util.List;
import java.util.Optional;
import java.util.UUID;

import com.projectbrain.crm.CrmViews.LeadView;
import org.springframework.jdbc.core.simple.JdbcClient;
import org.springframework.stereotype.Component;

/** Leads. Every method must run inside an organization transaction. */
@Component
class LeadStore {

	// The next follow-up comes from the most recently logged entry; one without a date means nothing is pending.
	private static final String SELECT = """
			SELECT l.id, l.company_name, l.contact_name, l.email, l.phone, l.source, l.status, l.lost_reason,
			    l.owner_user_id, l.notes, l.client_id, l.created_at, l.updated_at, l.version,
			    (SELECT f.next_follow_up_on FROM brain.follow_ups f
			     WHERE f.organization_id = l.organization_id AND f.lead_id = l.id
			     ORDER BY f.created_at DESC, f.id DESC LIMIT 1) AS next_follow_up_on
			FROM brain.leads l WHERE l.organization_id = :orgId
			""";

	private final JdbcClient jdbc;

	LeadStore(JdbcClient jdbc) {
		this.jdbc = jdbc;
	}

	List<LeadView> list(UUID orgId, String status) {
		return jdbc.sql(SELECT + " AND (CAST(:status AS text) IS NULL OR l.status = :status) "
				+ "ORDER BY l.created_at DESC, l.id LIMIT 500")
			.param("orgId", orgId)
			.param("status", status)
			.query((row, n) -> lead(row))
			.list();
	}

	Optional<LeadView> find(UUID orgId, UUID id) {
		return jdbc.sql(SELECT + " AND l.id = :id").param("orgId", orgId).param("id", id).query((row, n) -> lead(row))
			.optional();
	}

	Optional<LeadView> lock(UUID orgId, UUID id) {
		return jdbc.sql(SELECT + " AND l.id = :id FOR UPDATE OF l")
			.param("orgId", orgId)
			.param("id", id)
			.query((row, n) -> lead(row))
			.optional();
	}

	void insert(UUID orgId, UUID id, LeadFields fields, UUID by) {
		jdbc.sql("""
				INSERT INTO brain.leads (id, organization_id, company_name, contact_name, email, phone, source, status,
				    owner_user_id, notes, created_by)
				VALUES (:id, :orgId, :company, :contact, :email, :phone, :source, 'NEW', :owner, :notes, :by)
				""")
			.param("id", id)
			.param("orgId", orgId)
			.param("company", fields.companyName())
			.param("contact", fields.contactName())
			.param("email", fields.email())
			.param("phone", fields.phone())
			.param("source", fields.source())
			.param("owner", fields.ownerUserId())
			.param("notes", fields.notes())
			.param("by", by)
			.update();
	}

	void update(UUID orgId, UUID id, LeadFields fields, String status, String lostReason) {
		jdbc.sql("""
				UPDATE brain.leads SET company_name = :company, contact_name = :contact, email = :email, phone = :phone,
				    source = :source, owner_user_id = :owner, notes = :notes, status = :status, lost_reason = :reason,
				    updated_at = now(), version = version + 1
				WHERE organization_id = :orgId AND id = :id
				""")
			.param("orgId", orgId)
			.param("id", id)
			.param("company", fields.companyName())
			.param("contact", fields.contactName())
			.param("email", fields.email())
			.param("phone", fields.phone())
			.param("source", fields.source())
			.param("owner", fields.ownerUserId())
			.param("notes", fields.notes())
			.param("status", status)
			.param("reason", lostReason)
			.update();
	}

	/** Marks a lead won by the client it became. */
	void markWon(UUID orgId, UUID id, UUID clientId) {
		jdbc.sql("""
				UPDATE brain.leads SET status = 'WON', lost_reason = NULL, client_id = :clientId, updated_at = now(),
				    version = version + 1
				WHERE organization_id = :orgId AND id = :id
				""")
			.param("orgId", orgId)
			.param("id", id)
			.param("clientId", clientId)
			.update();
	}

	record LeadFields(String companyName, String contactName, String email, String phone, String source,
			UUID ownerUserId, String notes) {
	}

	private static LeadView lead(ResultSet row) throws SQLException {
		return new LeadView(row.getObject("id", UUID.class), row.getString("company_name"),
				row.getString("contact_name"), row.getString("email"), row.getString("phone"), row.getString("source"),
				row.getString("status"), row.getString("lost_reason"), row.getObject("owner_user_id", UUID.class),
				row.getString("notes"), row.getObject("client_id", UUID.class),
				row.getObject("next_follow_up_on", LocalDate.class), row.getObject("created_at", OffsetDateTime.class),
				row.getObject("updated_at", OffsetDateTime.class), row.getLong("version"));
	}

}
