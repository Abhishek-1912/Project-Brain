package com.projectbrain.commercial;

import java.math.BigDecimal;
import java.sql.ResultSet;
import java.sql.SQLException;
import java.time.LocalDate;
import java.time.OffsetDateTime;
import java.util.List;
import java.util.Optional;
import java.util.UUID;

import com.projectbrain.billing.api.Money;
import org.springframework.jdbc.core.simple.JdbcClient;
import org.springframework.stereotype.Component;

/** Quotations and their lines. Every method must run inside an organization transaction. */
@Component
class QuotationStore {

	private static final String SELECT = """
			SELECT id, opportunity_id, number, title, currency, valid_until, notes, tax_label, tax_percent, subtotal,
			    tax_amount, total, status, revised_from_id, sent_at, outcome_at, version
			FROM brain.quotations WHERE organization_id = :orgId
			""";

	private final JdbcClient jdbc;

	QuotationStore(JdbcClient jdbc) {
		this.jdbc = jdbc;
	}

	List<Quotation> list(UUID orgId, UUID opportunityId) {
		return jdbc.sql(SELECT + " AND opportunity_id = :opportunityId ORDER BY created_at DESC LIMIT 200")
			.param("orgId", orgId)
			.param("opportunityId", opportunityId)
			.query((row, n) -> quotation(row))
			.list();
	}

	Optional<Quotation> find(UUID orgId, UUID id) {
		return jdbc.sql(SELECT + " AND id = :id").param("orgId", orgId).param("id", id).query((row, n) -> quotation(row))
			.optional();
	}

	Optional<Quotation> lock(UUID orgId, UUID id) {
		return jdbc.sql(SELECT + " AND id = :id FOR UPDATE")
			.param("orgId", orgId)
			.param("id", id)
			.query((row, n) -> quotation(row))
			.optional();
	}

	List<Line> lines(UUID orgId, UUID quotationId) {
		return jdbc.sql("""
				SELECT position, description, quantity, unit_price, amount FROM brain.quotation_lines
				WHERE organization_id = :orgId AND quotation_id = :id ORDER BY position
				""")
			.param("orgId", orgId)
			.param("id", quotationId)
			.query((row, n) -> new Line(row.getInt("position"), row.getString("description"),
					row.getBigDecimal("quantity"), row.getBigDecimal("unit_price"), row.getBigDecimal("amount")))
			.list();
	}

	void insert(UUID orgId, UUID id, UUID opportunityId, Fields f, UUID revisedFrom, UUID by) {
		Money.Totals totals = totals(f);
		jdbc.sql("""
				INSERT INTO brain.quotations (id, organization_id, opportunity_id, title, currency, valid_until, notes,
				    tax_label, tax_percent, subtotal, tax_amount, total, revised_from_id, created_by)
				VALUES (:id, :orgId, :opportunityId, :title, :currency, :validUntil, :notes, :taxLabel, :taxPercent,
				    :subtotal, :taxAmount, :total, :revisedFrom, :by)
				""")
			.param("id", id)
			.param("orgId", orgId)
			.param("opportunityId", opportunityId)
			.param("title", f.title())
			.param("currency", f.currency())
			.param("validUntil", f.validUntil())
			.param("notes", f.notes())
			.param("taxLabel", f.taxLabel())
			.param("taxPercent", f.taxPercent())
			.param("subtotal", totals.subtotal())
			.param("taxAmount", totals.taxAmount())
			.param("total", totals.total())
			.param("revisedFrom", revisedFrom)
			.param("by", by)
			.update();
		insertLines(orgId, id, f.lines(), totals);
	}

	void update(UUID orgId, UUID id, Fields f) {
		Money.Totals totals = totals(f);
		jdbc.sql("""
				UPDATE brain.quotations SET title = :title, currency = :currency, valid_until = :validUntil,
				    notes = :notes, tax_label = :taxLabel, tax_percent = :taxPercent, subtotal = :subtotal,
				    tax_amount = :taxAmount, total = :total, updated_at = now(), version = version + 1
				WHERE organization_id = :orgId AND id = :id
				""")
			.param("orgId", orgId)
			.param("id", id)
			.param("title", f.title())
			.param("currency", f.currency())
			.param("validUntil", f.validUntil())
			.param("notes", f.notes())
			.param("taxLabel", f.taxLabel())
			.param("taxPercent", f.taxPercent())
			.param("subtotal", totals.subtotal())
			.param("taxAmount", totals.taxAmount())
			.param("total", totals.total())
			.update();
		jdbc.sql("DELETE FROM brain.quotation_lines WHERE organization_id = :orgId AND quotation_id = :id")
			.param("orgId", orgId)
			.param("id", id)
			.update();
		insertLines(orgId, id, f.lines(), totals);
	}

	void markSent(UUID orgId, UUID id, String number, UUID by) {
		jdbc.sql("""
				UPDATE brain.quotations SET status = 'SENT', number = :number, sent_at = now(), sent_by = :by,
				    updated_at = now(), version = version + 1
				WHERE organization_id = :orgId AND id = :id
				""").param("orgId", orgId).param("id", id).param("number", number).param("by", by).update();
	}

	void setStatus(UUID orgId, UUID id, String status, UUID outcomeBy) {
		jdbc.sql("""
				UPDATE brain.quotations SET status = :status,
				    outcome_at = CASE WHEN :status IN ('ACCEPTED', 'REJECTED') THEN now() ELSE outcome_at END,
				    outcome_by = CASE WHEN :status IN ('ACCEPTED', 'REJECTED') THEN CAST(:by AS uuid) ELSE outcome_by END,
				    updated_at = now(), version = version + 1
				WHERE organization_id = :orgId AND id = :id
				""").param("orgId", orgId).param("id", id).param("status", status).param("by", outcomeBy).update();
	}

	void delete(UUID orgId, UUID id) {
		jdbc.sql("DELETE FROM brain.quotations WHERE organization_id = :orgId AND id = :id")
			.param("orgId", orgId)
			.param("id", id)
			.update();
	}

	boolean usedByProposal(UUID orgId, UUID id, boolean sentOnly) {
		return jdbc.sql("""
				SELECT EXISTS (SELECT 1 FROM brain.proposals WHERE organization_id = :orgId AND quotation_id = :id
				               AND (NOT :sentOnly OR status = 'SENT'))
				""").param("orgId", orgId).param("id", id).param("sentOnly", sentOnly).query(Boolean.class).single();
	}

	private void insertLines(UUID orgId, UUID quotationId, List<LineInput> lines, Money.Totals totals) {
		for (int i = 0; i < lines.size(); i++) {
			LineInput line = lines.get(i);
			jdbc.sql("""
					INSERT INTO brain.quotation_lines (id, organization_id, quotation_id, position, description, quantity,
					    unit_price, amount)
					VALUES (:id, :orgId, :quotationId, :position, :description, :quantity, :unitPrice, :amount)
					""")
				.param("id", UUID.randomUUID())
				.param("orgId", orgId)
				.param("quotationId", quotationId)
				.param("position", i + 1)
				.param("description", line.description())
				.param("quantity", line.quantity())
				.param("unitPrice", line.unitPrice())
				.param("amount", totals.lineAmounts().get(i))
				.update();
		}
	}

	private static Money.Totals totals(Fields f) {
		return Money.totals(f.lines().stream().map(l -> new Money.Line(l.quantity(), l.unitPrice())).toList(),
				f.taxPercent());
	}

	record Quotation(UUID id, UUID opportunityId, String number, String title, String currency, LocalDate validUntil,
			String notes, String taxLabel, BigDecimal taxPercent, BigDecimal subtotal, BigDecimal taxAmount,
			BigDecimal total, String status, UUID revisedFromId, OffsetDateTime sentAt, OffsetDateTime outcomeAt,
			long version) {
	}

	record Line(int position, String description, BigDecimal quantity, BigDecimal unitPrice, BigDecimal amount) {
	}

	record LineInput(String description, BigDecimal quantity, BigDecimal unitPrice) {
	}

	record Fields(String title, String currency, LocalDate validUntil, String notes, String taxLabel,
			BigDecimal taxPercent, List<LineInput> lines) {

		Fields withTax(String label, BigDecimal percent) {
			return new Fields(title, currency, validUntil, notes, label, percent, lines);
		}

	}

	private static Quotation quotation(ResultSet row) throws SQLException {
		return new Quotation(row.getObject("id", UUID.class), row.getObject("opportunity_id", UUID.class),
				row.getString("number"), row.getString("title"), row.getString("currency"),
				row.getObject("valid_until", LocalDate.class), row.getString("notes"), row.getString("tax_label"),
				row.getBigDecimal("tax_percent"), row.getBigDecimal("subtotal"), row.getBigDecimal("tax_amount"),
				row.getBigDecimal("total"), row.getString("status"), row.getObject("revised_from_id", UUID.class),
				row.getObject("sent_at", OffsetDateTime.class), row.getObject("outcome_at", OffsetDateTime.class),
				row.getLong("version"));
	}

}
