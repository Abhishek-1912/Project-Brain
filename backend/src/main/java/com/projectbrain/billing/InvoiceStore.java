package com.projectbrain.billing;

import java.math.BigDecimal;
import java.sql.ResultSet;
import java.sql.SQLException;
import java.time.LocalDate;
import java.time.OffsetDateTime;
import java.util.List;
import java.util.Optional;
import java.util.UUID;

import com.projectbrain.billing.api.BillingParties.Party;
import com.projectbrain.billing.api.Money;
import org.springframework.jdbc.core.simple.JdbcClient;
import org.springframework.stereotype.Component;
import tools.jackson.databind.json.JsonMapper;

/**
 * Invoices, their lines and their payments. Team methods run inside an organization transaction; reads without an
 * organization filter rely on row-level security, so they are also safe inside a portal transaction.
 */
@Component
class InvoiceStore {

	private static final JsonMapper JSON = JsonMapper.builder().build();

	private static final String SELECT = """
			SELECT id, client_id, project_id, contract_id, milestone_id, number, currency, issue_date, due_date, notes,
			    tax_label, tax_percent, subtotal, tax_amount, total, amount_paid, seller::text AS seller,
			    buyer::text AS buyer, status, sent_at, cancelled_at, cancel_reason, version
			FROM brain.invoices
			""";

	private final JdbcClient jdbc;

	InvoiceStore(JdbcClient jdbc) {
		this.jdbc = jdbc;
	}

	/** Filters are optional. Overdue means sent or partly paid and past the due date. */
	List<Invoice> list(UUID clientId, UUID projectId, String status, boolean overdueOnly, LocalDate today) {
		return jdbc.sql(SELECT + """
				WHERE (CAST(:clientId AS uuid) IS NULL OR client_id = :clientId)
				  AND (CAST(:projectId AS uuid) IS NULL OR project_id = :projectId)
				  AND (CAST(:status AS text) IS NULL OR status = :status)
				  AND (NOT :overdue OR (status IN ('SENT', 'PARTLY_PAID') AND due_date < :today))
				ORDER BY created_at DESC LIMIT 500
				""")
			.param("clientId", clientId)
			.param("projectId", projectId)
			.param("status", status)
			.param("overdue", overdueOnly)
			.param("today", today)
			.query((row, n) -> invoice(row))
			.list();
	}

	Optional<Invoice> find(UUID id) {
		return jdbc.sql(SELECT + " WHERE id = :id").param("id", id).query((row, n) -> invoice(row)).optional();
	}

	Optional<Invoice> lock(UUID orgId, UUID id) {
		return jdbc.sql(SELECT + " WHERE organization_id = :orgId AND id = :id FOR UPDATE")
			.param("orgId", orgId)
			.param("id", id)
			.query((row, n) -> invoice(row))
			.optional();
	}

	List<Line> lines(UUID invoiceId) {
		return jdbc.sql("""
				SELECT position, description, quantity, unit_price, amount FROM brain.invoice_lines
				WHERE invoice_id = :id ORDER BY position
				""")
			.param("id", invoiceId)
			.query((row, n) -> new Line(row.getInt("position"), row.getString("description"),
					row.getBigDecimal("quantity"), row.getBigDecimal("unit_price"), row.getBigDecimal("amount")))
			.list();
	}

	List<Payment> payments(UUID invoiceId) {
		return jdbc.sql("""
				SELECT id, amount, method, received_on, reference, note, gateway, voided_at, void_reason, created_at
				FROM brain.payments WHERE invoice_id = :id ORDER BY created_at, id
				""")
			.param("id", invoiceId)
			.query((row, n) -> new Payment(row.getObject("id", UUID.class), row.getBigDecimal("amount"),
					row.getString("method"), row.getObject("received_on", LocalDate.class), row.getString("reference"),
					row.getString("note"), row.getString("gateway"), row.getObject("voided_at", OffsetDateTime.class),
					row.getString("void_reason"), row.getObject("created_at", OffsetDateTime.class)))
			.list();
	}

	boolean hasLivePayment(UUID invoiceId) {
		return jdbc.sql("SELECT EXISTS (SELECT 1 FROM brain.payments WHERE invoice_id = :id AND voided_at IS NULL)")
			.param("id", invoiceId)
			.query(Boolean.class)
			.single();
	}

	void insert(UUID orgId, UUID id, UUID clientId, UUID projectId, UUID contractId, UUID milestoneId, Fields f,
			UUID by) {
		Money.Totals totals = totals(f);
		jdbc.sql("""
				INSERT INTO brain.invoices (id, organization_id, client_id, project_id, contract_id, milestone_id, currency,
				    due_date, notes, tax_label, tax_percent, subtotal, tax_amount, total, created_by)
				VALUES (:id, :orgId, :clientId, :projectId, :contractId, :milestoneId, :currency, :dueDate, :notes,
				    :taxLabel, :taxPercent, :subtotal, :taxAmount, :total, :by)
				""")
			.param("id", id)
			.param("orgId", orgId)
			.param("clientId", clientId)
			.param("projectId", projectId)
			.param("contractId", contractId)
			.param("milestoneId", milestoneId)
			.param("currency", f.currency())
			.param("dueDate", f.dueDate())
			.param("notes", f.notes())
			.param("taxLabel", f.taxLabel())
			.param("taxPercent", f.taxPercent())
			.param("subtotal", totals.subtotal())
			.param("taxAmount", totals.taxAmount())
			.param("total", totals.total())
			.param("by", by)
			.update();
		insertLines(orgId, clientId, id, f.lines(), totals);
	}

	void update(UUID orgId, UUID id, UUID clientId, Fields f) {
		Money.Totals totals = totals(f);
		jdbc.sql("""
				UPDATE brain.invoices SET currency = :currency, due_date = :dueDate, notes = :notes, tax_label = :taxLabel,
				    tax_percent = :taxPercent, subtotal = :subtotal, tax_amount = :taxAmount, total = :total,
				    updated_at = now(), version = version + 1
				WHERE organization_id = :orgId AND id = :id
				""")
			.param("orgId", orgId)
			.param("id", id)
			.param("currency", f.currency())
			.param("dueDate", f.dueDate())
			.param("notes", f.notes())
			.param("taxLabel", f.taxLabel())
			.param("taxPercent", f.taxPercent())
			.param("subtotal", totals.subtotal())
			.param("taxAmount", totals.taxAmount())
			.param("total", totals.total())
			.update();
		jdbc.sql("DELETE FROM brain.invoice_lines WHERE organization_id = :orgId AND invoice_id = :id")
			.param("orgId", orgId)
			.param("id", id)
			.update();
		insertLines(orgId, clientId, id, f.lines(), totals);
	}

	void markSent(UUID orgId, UUID id, String number, LocalDate issueDate, LocalDate dueDate, Party seller, Party buyer,
			UUID by) {
		jdbc.sql("""
				UPDATE brain.invoices SET status = 'SENT', number = :number, issue_date = :issueDate, due_date = :dueDate,
				    seller = CAST(:seller AS jsonb), buyer = CAST(:buyer AS jsonb), sent_at = now(), sent_by = :by,
				    updated_at = now(), version = version + 1
				WHERE organization_id = :orgId AND id = :id
				""")
			.param("orgId", orgId)
			.param("id", id)
			.param("number", number)
			.param("issueDate", issueDate)
			.param("dueDate", dueDate)
			.param("seller", JSON.writeValueAsString(seller))
			.param("buyer", JSON.writeValueAsString(buyer))
			.param("by", by)
			.update();
	}

	void markCancelled(UUID orgId, UUID id, String reason, UUID by) {
		jdbc.sql("""
				UPDATE brain.invoices SET status = 'CANCELLED', cancelled_at = now(), cancelled_by = :by,
				    cancel_reason = :reason, updated_at = now(), version = version + 1
				WHERE organization_id = :orgId AND id = :id
				""").param("orgId", orgId).param("id", id).param("reason", reason).param("by", by).update();
	}

	/** Sets the amount paid and the status that follows from it. */
	void setPaid(UUID orgId, UUID id, BigDecimal amountPaid, String status) {
		jdbc.sql("""
				UPDATE brain.invoices SET amount_paid = :paid, status = :status, updated_at = now(), version = version + 1
				WHERE organization_id = :orgId AND id = :id
				""").param("orgId", orgId).param("id", id).param("paid", amountPaid).param("status", status).update();
	}

	void delete(UUID orgId, UUID id) {
		jdbc.sql("DELETE FROM brain.invoices WHERE organization_id = :orgId AND id = :id")
			.param("orgId", orgId)
			.param("id", id)
			.update();
	}

	/** Non-draft, non-cancelled invoices of a project, per currency, most used currency first. */
	List<RevenueRow> revenue(UUID orgId, UUID projectId) {
		return jdbc.sql("""
				SELECT currency, sum(subtotal) AS subtotal, sum(total) AS total, sum(amount_paid) AS received
				FROM brain.invoices
				WHERE organization_id = :orgId AND project_id = :projectId AND status NOT IN ('DRAFT', 'CANCELLED')
				GROUP BY currency ORDER BY count(*) DESC, currency
				""")
			.param("orgId", orgId)
			.param("projectId", projectId)
			.query((row, n) -> new RevenueRow(row.getString("currency"), row.getBigDecimal("subtotal"),
					row.getBigDecimal("total"), row.getBigDecimal("received")))
			.list();
	}

	private void insertLines(UUID orgId, UUID clientId, UUID invoiceId, List<LineInput> lines, Money.Totals totals) {
		for (int i = 0; i < lines.size(); i++) {
			LineInput line = lines.get(i);
			jdbc.sql("""
					INSERT INTO brain.invoice_lines (id, organization_id, client_id, invoice_id, position, description,
					    quantity, unit_price, amount)
					VALUES (:id, :orgId, :clientId, :invoiceId, :position, :description, :quantity, :unitPrice, :amount)
					""")
				.param("id", UUID.randomUUID())
				.param("orgId", orgId)
				.param("clientId", clientId)
				.param("invoiceId", invoiceId)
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

	record Invoice(UUID id, UUID clientId, UUID projectId, UUID contractId, UUID milestoneId, String number,
			String currency, LocalDate issueDate, LocalDate dueDate, String notes, String taxLabel, BigDecimal taxPercent,
			BigDecimal subtotal, BigDecimal taxAmount, BigDecimal total, BigDecimal amountPaid, Party seller, Party buyer,
			String status, OffsetDateTime sentAt, OffsetDateTime cancelledAt, String cancelReason, long version) {
	}

	record Line(int position, String description, BigDecimal quantity, BigDecimal unitPrice, BigDecimal amount) {
	}

	record LineInput(String description, BigDecimal quantity, BigDecimal unitPrice) {
	}

	record Payment(UUID id, BigDecimal amount, String method, LocalDate receivedOn, String reference, String note,
			String gateway, OffsetDateTime voidedAt, String voidReason, OffsetDateTime createdAt) {
	}

	record RevenueRow(String currency, BigDecimal subtotal, BigDecimal total, BigDecimal received) {
	}

	record Fields(String currency, LocalDate dueDate, String notes, String taxLabel, BigDecimal taxPercent,
			List<LineInput> lines) {

		Fields with(LocalDate due, String label, BigDecimal percent) {
			return new Fields(currency, due, notes, label, percent, lines);
		}

	}

	private static Invoice invoice(ResultSet row) throws SQLException {
		String seller = row.getString("seller");
		String buyer = row.getString("buyer");
		return new Invoice(row.getObject("id", UUID.class), row.getObject("client_id", UUID.class),
				row.getObject("project_id", UUID.class), row.getObject("contract_id", UUID.class),
				row.getObject("milestone_id", UUID.class), row.getString("number"), row.getString("currency"),
				row.getObject("issue_date", LocalDate.class), row.getObject("due_date", LocalDate.class),
				row.getString("notes"), row.getString("tax_label"), row.getBigDecimal("tax_percent"),
				row.getBigDecimal("subtotal"), row.getBigDecimal("tax_amount"), row.getBigDecimal("total"),
				row.getBigDecimal("amount_paid"), seller == null ? null : JSON.readValue(seller, Party.class),
				buyer == null ? null : JSON.readValue(buyer, Party.class), row.getString("status"),
				row.getObject("sent_at", OffsetDateTime.class), row.getObject("cancelled_at", OffsetDateTime.class),
				row.getString("cancel_reason"), row.getLong("version"));
	}

}
