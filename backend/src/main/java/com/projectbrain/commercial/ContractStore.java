package com.projectbrain.commercial;

import java.math.BigDecimal;
import java.sql.ResultSet;
import java.sql.SQLException;
import java.time.LocalDate;
import java.time.OffsetDateTime;
import java.util.List;
import java.util.Optional;
import java.util.UUID;

import com.projectbrain.billing.api.BillingParties.Party;
import org.springframework.jdbc.core.simple.JdbcClient;
import org.springframework.stereotype.Component;
import tools.jackson.databind.json.JsonMapper;

/**
 * Contracts and their milestones. Team methods run inside an organization transaction. The portal methods read only
 * what the portal policies show, so they are safe inside a portal transaction.
 */
@Component
class ContractStore {

	private static final JsonMapper JSON = JsonMapper.builder().build();

	private static final String SELECT = """
			SELECT id, client_id, project_id, scope_version_id, proposal_id, number, title, starts_on, currency,
			    ownership_terms, confidentiality_terms, payment_terms, total, seller::text AS seller, buyer::text AS buyer,
			    status, sent_at, withdrawn_at, decided_by_name, decided_at, decision_comment, version
			FROM brain.contracts
			""";

	private final JdbcClient jdbc;

	ContractStore(JdbcClient jdbc) {
		this.jdbc = jdbc;
	}

	List<Contract> list(UUID orgId, UUID projectId, UUID clientId) {
		return jdbc.sql(SELECT + """
				WHERE organization_id = :orgId AND (CAST(:projectId AS uuid) IS NULL OR project_id = :projectId)
				  AND (CAST(:clientId AS uuid) IS NULL OR client_id = :clientId)
				ORDER BY created_at DESC LIMIT 200
				""")
			.param("orgId", orgId)
			.param("projectId", projectId)
			.param("clientId", clientId)
			.query((row, n) -> contract(row))
			.list();
	}

	Optional<Contract> find(UUID orgId, UUID id) {
		return jdbc.sql(SELECT + " WHERE organization_id = :orgId AND id = :id")
			.param("orgId", orgId)
			.param("id", id)
			.query((row, n) -> contract(row))
			.optional();
	}

	Optional<Contract> lock(UUID orgId, UUID id) {
		return jdbc.sql(SELECT + " WHERE organization_id = :orgId AND id = :id FOR UPDATE")
			.param("orgId", orgId)
			.param("id", id)
			.query((row, n) -> contract(row))
			.optional();
	}

	/** Sent and decided contracts the current portal client may see. Call only inside a portal transaction. */
	List<Contract> portalList(UUID projectId) {
		return jdbc.sql(SELECT + " WHERE (CAST(:projectId AS uuid) IS NULL OR project_id = :projectId) "
				+ "ORDER BY sent_at DESC LIMIT 200")
			.param("projectId", projectId)
			.query((row, n) -> contract(row))
			.list();
	}

	/** Call only inside a portal transaction. */
	Optional<Contract> portalFind(UUID id) {
		return jdbc.sql(SELECT + " WHERE id = :id").param("id", id).query((row, n) -> contract(row)).optional();
	}

	List<Milestone> milestones(UUID contractId) {
		return jdbc.sql("""
				SELECT id, position, title, amount, due_on, due_note, invoice_id FROM brain.contract_milestones
				WHERE contract_id = :id ORDER BY position
				""")
			.param("id", contractId)
			.query((row, n) -> new Milestone(row.getObject("id", UUID.class), row.getInt("position"),
					row.getString("title"), row.getBigDecimal("amount"), row.getObject("due_on", LocalDate.class),
					row.getString("due_note"), row.getObject("invoice_id", UUID.class)))
			.list();
	}

	boolean hasSent(UUID orgId, UUID projectId) {
		return jdbc.sql("SELECT EXISTS (SELECT 1 FROM brain.contracts WHERE organization_id = :orgId "
				+ "AND project_id = :projectId AND status = 'SENT')")
			.param("orgId", orgId)
			.param("projectId", projectId)
			.query(Boolean.class)
			.single();
	}

	int nextNumber(UUID orgId, UUID projectId) {
		return jdbc.sql("SELECT coalesce(max(number), 0) + 1 FROM brain.contracts "
				+ "WHERE organization_id = :orgId AND project_id = :projectId")
			.param("orgId", orgId)
			.param("projectId", projectId)
			.query(Integer.class)
			.single();
	}

	void insert(UUID orgId, UUID id, UUID clientId, UUID projectId, Fields f, UUID by) {
		jdbc.sql("""
				INSERT INTO brain.contracts (id, organization_id, client_id, project_id, scope_version_id, proposal_id,
				    title, starts_on, currency, ownership_terms, confidentiality_terms, payment_terms, total, created_by)
				VALUES (:id, :orgId, :clientId, :projectId, :scopeVersionId, :proposalId, :title, :startsOn, :currency,
				    :ownershipTerms, :confidentialityTerms, :paymentTerms, :total, :by)
				""")
			.param("id", id)
			.param("orgId", orgId)
			.param("clientId", clientId)
			.param("projectId", projectId)
			.param("scopeVersionId", f.scopeVersionId())
			.param("proposalId", f.proposalId())
			.param("title", f.title())
			.param("startsOn", f.startsOn())
			.param("currency", f.currency())
			.param("ownershipTerms", f.ownershipTerms())
			.param("confidentialityTerms", f.confidentialityTerms())
			.param("paymentTerms", f.paymentTerms())
			.param("total", f.total())
			.param("by", by)
			.update();
		insertMilestones(orgId, clientId, id, f.milestones());
	}

	void update(UUID orgId, UUID id, UUID clientId, Fields f) {
		jdbc.sql("""
				UPDATE brain.contracts SET scope_version_id = :scopeVersionId, proposal_id = :proposalId, title = :title,
				    starts_on = :startsOn, currency = :currency, ownership_terms = :ownershipTerms,
				    confidentiality_terms = :confidentialityTerms, payment_terms = :paymentTerms, total = :total,
				    updated_at = now(), version = version + 1
				WHERE organization_id = :orgId AND id = :id
				""")
			.param("orgId", orgId)
			.param("id", id)
			.param("scopeVersionId", f.scopeVersionId())
			.param("proposalId", f.proposalId())
			.param("title", f.title())
			.param("startsOn", f.startsOn())
			.param("currency", f.currency())
			.param("ownershipTerms", f.ownershipTerms())
			.param("confidentialityTerms", f.confidentialityTerms())
			.param("paymentTerms", f.paymentTerms())
			.param("total", f.total())
			.update();
		jdbc.sql("DELETE FROM brain.contract_milestones WHERE organization_id = :orgId AND contract_id = :id")
			.param("orgId", orgId)
			.param("id", id)
			.update();
		insertMilestones(orgId, clientId, id, f.milestones());
	}

	void markSent(UUID orgId, UUID id, int number, Party seller, Party buyer, UUID by) {
		jdbc.sql("""
				UPDATE brain.contracts SET status = 'SENT', number = :number, seller = CAST(:seller AS jsonb),
				    buyer = CAST(:buyer AS jsonb), sent_at = now(), sent_by = :by, updated_at = now(),
				    version = version + 1
				WHERE organization_id = :orgId AND id = :id
				""")
			.param("orgId", orgId)
			.param("id", id)
			.param("number", number)
			.param("seller", JSON.writeValueAsString(seller))
			.param("buyer", JSON.writeValueAsString(buyer))
			.param("by", by)
			.update();
	}

	void markWithdrawn(UUID orgId, UUID id, UUID by) {
		jdbc.sql("""
				UPDATE brain.contracts SET status = 'WITHDRAWN', withdrawn_at = now(), withdrawn_by = :by,
				    updated_at = now(), version = version + 1
				WHERE organization_id = :orgId AND id = :id
				""").param("orgId", orgId).param("id", id).param("by", by).update();
	}

	void delete(UUID orgId, UUID id) {
		jdbc.sql("DELETE FROM brain.contracts WHERE organization_id = :orgId AND id = :id")
			.param("orgId", orgId)
			.param("id", id)
			.update();
	}

	Optional<MilestoneRow> milestone(UUID orgId, UUID contractId, UUID milestoneId) {
		return jdbc.sql("""
				SELECT m.id, m.contract_id, c.client_id, c.project_id, c.status, m.title, m.amount, c.currency, m.invoice_id
				FROM brain.contract_milestones m
				JOIN brain.contracts c ON c.organization_id = m.organization_id AND c.id = m.contract_id
				WHERE m.organization_id = :orgId AND m.contract_id = :contractId AND m.id = :milestoneId
				FOR UPDATE OF m
				""")
			.param("orgId", orgId)
			.param("contractId", contractId)
			.param("milestoneId", milestoneId)
			.query((row, n) -> new MilestoneRow(row.getObject("id", UUID.class),
					row.getObject("contract_id", UUID.class), row.getObject("client_id", UUID.class),
					row.getObject("project_id", UUID.class), row.getString("status"), row.getString("title"),
					row.getBigDecimal("amount"), row.getString("currency"), row.getObject("invoice_id", UUID.class)))
			.optional();
	}

	void setMilestoneInvoice(UUID orgId, UUID milestoneId, UUID invoiceId) {
		jdbc.sql("UPDATE brain.contract_milestones SET invoice_id = :invoiceId "
				+ "WHERE organization_id = :orgId AND id = :id")
			.param("orgId", orgId)
			.param("id", milestoneId)
			.param("invoiceId", invoiceId)
			.update();
	}

	private void insertMilestones(UUID orgId, UUID clientId, UUID contractId, List<MilestoneInput> milestones) {
		for (int i = 0; i < milestones.size(); i++) {
			MilestoneInput m = milestones.get(i);
			jdbc.sql("""
					INSERT INTO brain.contract_milestones (id, organization_id, client_id, contract_id, position, title,
					    amount, due_on, due_note)
					VALUES (:id, :orgId, :clientId, :contractId, :position, :title, :amount, :dueOn, :dueNote)
					""")
				.param("id", UUID.randomUUID())
				.param("orgId", orgId)
				.param("clientId", clientId)
				.param("contractId", contractId)
				.param("position", i + 1)
				.param("title", m.title())
				.param("amount", m.amount())
				.param("dueOn", m.dueOn())
				.param("dueNote", m.dueNote())
				.update();
		}
	}

	record Contract(UUID id, UUID clientId, UUID projectId, UUID scopeVersionId, UUID proposalId, Integer number,
			String title, LocalDate startsOn, String currency, String ownershipTerms, String confidentialityTerms,
			String paymentTerms, BigDecimal total, Party seller, Party buyer, String status, OffsetDateTime sentAt,
			OffsetDateTime withdrawnAt, String decidedByName, OffsetDateTime decidedAt, String decisionComment,
			long version) {
	}

	record Milestone(UUID id, int position, String title, BigDecimal amount, LocalDate dueOn, String dueNote,
			UUID invoiceId) {
	}

	record MilestoneRow(UUID id, UUID contractId, UUID clientId, UUID projectId, String contractStatus, String title,
			BigDecimal amount, String currency, UUID invoiceId) {
	}

	record MilestoneInput(String title, BigDecimal amount, LocalDate dueOn, String dueNote) {
	}

	record Fields(UUID scopeVersionId, UUID proposalId, String title, LocalDate startsOn, String currency,
			String ownershipTerms, String confidentialityTerms, String paymentTerms, List<MilestoneInput> milestones) {

		BigDecimal total() {
			return milestones.stream().map(MilestoneInput::amount).reduce(BigDecimal.ZERO, BigDecimal::add);
		}

	}

	private static Contract contract(ResultSet row) throws SQLException {
		String seller = row.getString("seller");
		String buyer = row.getString("buyer");
		return new Contract(row.getObject("id", UUID.class), row.getObject("client_id", UUID.class),
				row.getObject("project_id", UUID.class), row.getObject("scope_version_id", UUID.class),
				row.getObject("proposal_id", UUID.class), (Integer) row.getObject("number"), row.getString("title"),
				row.getObject("starts_on", LocalDate.class), row.getString("currency"), row.getString("ownership_terms"),
				row.getString("confidentiality_terms"), row.getString("payment_terms"), row.getBigDecimal("total"),
				seller == null ? null : JSON.readValue(seller, Party.class),
				buyer == null ? null : JSON.readValue(buyer, Party.class), row.getString("status"),
				row.getObject("sent_at", OffsetDateTime.class), row.getObject("withdrawn_at", OffsetDateTime.class),
				row.getString("decided_by_name"), row.getObject("decided_at", OffsetDateTime.class),
				row.getString("decision_comment"), row.getLong("version"));
	}

}
