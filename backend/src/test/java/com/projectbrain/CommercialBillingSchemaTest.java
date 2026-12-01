package com.projectbrain;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;

import java.math.BigDecimal;
import java.sql.Connection;
import java.sql.PreparedStatement;
import java.sql.ResultSet;
import java.sql.SQLException;
import java.util.List;
import java.util.UUID;

import com.projectbrain.support.TeamApiTestBase;
import org.junit.jupiter.api.Test;

/** Phase 9 part B schema. Tenant and portal cases connect as brain_app, so row-level security and grants apply. */
class CommercialBillingSchemaTest extends TeamApiTestBase {

	private static final String CHECK_VIOLATION = "23514";

	private static final String UNIQUE_VIOLATION = "23505";

	private static final String NO_PRIVILEGE = "42501";

	private static final List<String> NEW_TABLES = List.of("billing_settings", "document_counters", "quotations",
			"quotation_lines", "proposals", "contracts", "contract_milestones", "invoices", "invoice_lines", "payments",
			"payment_orders");

	@Test
	void newTablesForceRowLevelSecurity() throws Exception {
		assertThat(countRows("""
				SELECT count(*) FROM pg_class c JOIN pg_namespace n ON n.oid = c.relnamespace
				WHERE n.nspname = 'brain' AND c.relrowsecurity AND c.relforcerowsecurity AND c.relname = ANY (?)
				""", (Object) NEW_TABLES.toArray(String[]::new))).isEqualTo(NEW_TABLES.size());
	}

	@Test
	void everyNewTableHidesOtherOrganizations() throws Exception {
		UUID owner = seedProfile();
		UUID org = seedOrg(owner);
		Fixture other = fixture();
		execute("INSERT INTO brain.billing_settings (organization_id, legal_name) VALUES (?, 'Other Co')", other.org);
		execute("INSERT INTO brain.document_counters (organization_id, kind, year, last_number) VALUES (?, 'INVOICE', 2026, 1)",
				other.org);
		UUID quotation = seedQuotation(other);
		execute("INSERT INTO brain.quotation_lines (id, organization_id, quotation_id, position, description, quantity, "
				+ "unit_price, amount) VALUES (?, ?, ?, 1, 'Work', 1, 10, 10)", UUID.randomUUID(), other.org, quotation);
		execute("INSERT INTO brain.proposals (id, organization_id, opportunity_id, title, status, created_by) "
				+ "VALUES (?, ?, ?, 'Proposal', 'DRAFT', ?)", UUID.randomUUID(), other.org, other.opportunity, other.owner);
		UUID contract = seedContract(other, 1, "SENT");
		seedMilestone(other, contract);
		UUID invoice = seedInvoice(other, "SENT", "INV-2026-0001");
		seedInvoiceLine(other, invoice);
		seedManualPayment(other, invoice, "10.00");
		seedOrder(other, invoice, "order_x", "10.00");

		for (String table : NEW_TABLES) {
			String sql = "SELECT count(*) FROM brain." + table + " WHERE organization_id = '" + other.org + "'";
			assertThat(countAs(owner, org.toString(), "", sql)).as(table).isZero();
			assertThat(countAs(other.owner, other.org.toString(), "", sql)).as(table).isPositive();
		}
	}

	@Test
	void aPortalContextSeesNoInternalCommercialRows() throws Exception {
		Fixture f = fixture();
		execute("INSERT INTO brain.billing_settings (organization_id, legal_name) VALUES (?, 'Seller')", f.org);
		seedQuotation(f);
		UUID quotation = seedQuotation(f);
		execute("INSERT INTO brain.proposals (id, organization_id, opportunity_id, quotation_id, title, status, created_by) "
				+ "VALUES (?, ?, ?, ?, 'Proposal', 'SENT', ?)", UUID.randomUUID(), f.org, f.opportunity, quotation, f.owner);
		seedContract(f, null, "DRAFT");
		UUID draft = seedInvoice(f, "DRAFT", null);
		seedInvoiceLine(f, draft);
		UUID sent = seedInvoice(f, "SENT", "INV-2026-0001");
		seedOrder(f, sent, "order_a", "118.00");
		for (String table : List.of("quotations", "quotation_lines", "proposals", "payment_orders", "billing_settings",
				"document_counters", "contracts", "contract_milestones", "invoice_lines")) {
			assertThat(portalCount(f, "SELECT count(*) FROM brain." + table)).as(table).isZero();
		}
		assertThat(portalCount(f, "SELECT count(*) FROM brain.invoices")).isEqualTo(1);
	}

	@Test
	void aClientUserReadsOnlyItsOwnSentInvoicesAndLivePayments() throws Exception {
		Fixture a = fixture();
		Fixture b = fixture();
		UUID invoice = seedInvoice(a, "PARTLY_PAID", "INV-2026-0001");
		seedInvoiceLine(a, invoice);
		seedManualPayment(a, invoice, "10.00");
		UUID voided = seedManualPayment(a, invoice, "5.00");
		execute("UPDATE brain.payments SET voided_at = now(), voided_by = ?, void_reason = 'Typo' WHERE id = ?", a.owner,
				voided);
		seedInvoice(b, "SENT", "INV-2026-0001");
		assertThat(portalCount(a, "SELECT count(*) FROM brain.invoices")).isEqualTo(1);
		assertThat(portalCount(a, "SELECT count(*) FROM brain.invoice_lines")).isEqualTo(1);
		assertThat(portalCount(a, "SELECT count(*) FROM brain.payments")).isEqualTo(1);
		assertThat(countAs(a.portalUser, "", b.client.toString(), "SELECT count(*) FROM brain.invoices")).isZero();
	}

	@Test
	void anUnlinkedProjectsInvoicesAreHiddenFromThePortal() throws Exception {
		Fixture f = fixture();
		seedInvoice(f, "SENT", "INV-2026-0001");
		execute("DELETE FROM brain.client_projects WHERE project_id = ?", f.project);
		assertThat(portalCount(f, "SELECT count(*) FROM brain.invoices")).isZero();
	}

	@Test
	void aClientUserReadsSentContractsAndTheirMilestones() throws Exception {
		Fixture f = fixture();
		UUID sent = seedContract(f, 1, "SENT");
		seedMilestone(f, sent);
		UUID draft = seedContract(f, null, "DRAFT");
		seedMilestone(f, draft);
		assertThat(portalCount(f, "SELECT count(*) FROM brain.contracts")).isEqualTo(1);
		assertThat(portalCount(f, "SELECT count(*) FROM brain.contract_milestones")).isEqualTo(1);
	}

	@Test
	void aProjectHasAtMostOneSentContract() throws Exception {
		Fixture f = fixture();
		seedContract(f, 1, "SENT");
		assertThatThrownBy(() -> seedContract(f, 2, "SENT"))
			.isInstanceOfSatisfying(SQLException.class, ex -> assertThat(ex.getSQLState()).isEqualTo(UNIQUE_VIOLATION));
	}

	@Test
	void aMilestoneHasAtMostOneLiveInvoice() throws Exception {
		Fixture f = fixture();
		UUID contract = seedContract(f, 1, "ACCEPTED");
		UUID milestone = seedMilestone(f, contract);
		UUID first = seedMilestoneInvoice(f, contract, milestone);
		assertThatThrownBy(() -> seedMilestoneInvoice(f, contract, milestone))
			.isInstanceOfSatisfying(SQLException.class, ex -> assertThat(ex.getSQLState()).isEqualTo(UNIQUE_VIOLATION));
		execute("UPDATE brain.invoices SET status = 'CANCELLED', number = 'INV-2026-0001', issue_date = current_date, "
				+ "seller = '{}', buyer = '{}', cancelled_at = now(), cancelled_by = ?, cancel_reason = 'Wrong' WHERE id = ?", f.owner, first);
		seedMilestoneInvoice(f, contract, milestone);
	}

	@Test
	void aSentInvoiceNeedsANumberAndADraftHasNone() throws Exception {
		Fixture f = fixture();
		assertThatThrownBy(() -> seedInvoice(f, "SENT", null))
			.isInstanceOfSatisfying(SQLException.class, ex -> assertThat(ex.getSQLState()).isEqualTo(CHECK_VIOLATION));
		assertThatThrownBy(() -> seedInvoice(f, "DRAFT", "INV-2026-0009"))
			.isInstanceOfSatisfying(SQLException.class, ex -> assertThat(ex.getSQLState()).isEqualTo(CHECK_VIOLATION));
	}

	@Test
	void paymentsAreAppendOnlyForTheAppApartFromVoiding() throws Exception {
		Fixture f = fixture();
		UUID invoice = seedInvoice(f, "SENT", "INV-2026-0001");
		UUID payment = seedManualPayment(f, invoice, "10.00");
		String org = f.org.toString();
		assertThatThrownBy(() -> countAs(f.owner, org, "",
				"WITH x AS (UPDATE brain.payments SET amount = 1 RETURNING 1) SELECT count(*) FROM x"))
			.isInstanceOfSatisfying(SQLException.class, ex -> assertThat(ex.getSQLState()).isEqualTo(NO_PRIVILEGE));
		assertThatThrownBy(() -> countAs(f.owner, org, "",
				"WITH x AS (DELETE FROM brain.payments RETURNING 1) SELECT count(*) FROM x"))
			.isInstanceOfSatisfying(SQLException.class, ex -> assertThat(ex.getSQLState()).isEqualTo(NO_PRIVILEGE));
		assertThat(countAs(f.owner, org, "", "WITH x AS (UPDATE brain.payments SET voided_at = now(), voided_by = '"
				+ f.owner + "', void_reason = 'Typo' WHERE id = '" + payment + "' RETURNING 1) SELECT count(*) FROM x"))
			.isEqualTo(1);
	}

	@Test
	void aGatewayPaymentCannotBeVoided() throws Exception {
		Fixture f = fixture();
		UUID invoice = seedInvoice(f, "SENT", "INV-2026-0001");
		assertThatThrownBy(() -> execute("INSERT INTO brain.payments (id, organization_id, client_id, invoice_id, amount, "
				+ "method, received_on, gateway, gateway_order_id, gateway_payment_id, voided_at, voided_by, void_reason) "
				+ "VALUES (?, ?, ?, ?, 10, 'GATEWAY', current_date, 'fake', 'o', 'p', now(), ?, 'No')", UUID.randomUUID(),
				f.org, f.client, invoice, f.owner))
			.isInstanceOfSatisfying(SQLException.class, ex -> assertThat(ex.getSQLState()).isEqualTo(CHECK_VIOLATION));
	}

	@Test
	void recordGatewayPaymentRecordsOnceAndChecksTheAmount() throws Exception {
		Fixture f = fixture();
		UUID invoice = seedInvoice(f, "SENT", "INV-2026-0001");
		seedOrder(f, invoice, "order_1", "118.00");
		assertThat(recordGateway("order_1", "pay_1", "100.00")).isEqualTo("AMOUNT_MISMATCH");
		assertThat(recordGateway("order_1", "pay_1", "118.00")).isEqualTo("OK");
		assertThat(recordGateway("order_1", "pay_1", "118.00")).isEqualTo("DUPLICATE");
		assertThat(recordGateway("order_missing", "pay_2", "118.00")).isEqualTo("NOT_FOUND");
		assertThat(countRows("SELECT count(*) FROM brain.invoices WHERE id = ? AND status = 'PAID' AND amount_paid = 118",
				invoice)).isEqualTo(1);
		assertThat(countRows("SELECT count(*) FROM brain.payment_orders WHERE gateway_order_id = 'order_1' "
				+ "AND status = 'PAID'")).isEqualTo(1);
		assertThat(countRows("SELECT count(*) FROM brain.audit_events WHERE action = 'GATEWAY_PAYMENT_RECORDED' "
				+ "AND actor_id = ? AND metadata ->> 'source' = 'GATEWAY'", f.portalUser)).isEqualTo(1);
	}

	@Test
	void recordGatewayPaymentStillRecordsOnAPaidInvoice() throws Exception {
		Fixture f = fixture();
		UUID invoice = seedInvoice(f, "SENT", "INV-2026-0001");
		seedOrder(f, invoice, "order_2", "118.00");
		seedManualPayment(f, invoice, "118.00");
		execute("UPDATE brain.invoices SET amount_paid = 118, status = 'PAID' WHERE id = ?", invoice);
		assertThat(recordGateway("order_2", "pay_9", "118.00")).isEqualTo("OK");
		assertThat(countRows("SELECT count(*) FROM brain.invoices WHERE id = ? AND status = 'PAID' AND amount_paid = 236",
				invoice)).isEqualTo(1);
	}

	@Test
	void portalCreatePaymentOrderNeedsTheExactAmountDue() throws Exception {
		Fixture f = fixture();
		Fixture other = fixture();
		UUID invoice = seedInvoice(f, "SENT", "INV-2026-0001");
		UUID foreign = seedInvoice(other, "SENT", "INV-2026-0001");
		assertThat(createOrder(f, invoice, "o_wrong", "10.00")).isNull();
		assertThat(createOrder(f, foreign, "o_foreign", "118.00")).isNull();
		assertThat(createOrder(f, invoice, "o_ok", "118.00")).isNotNull();
		assertThat(countRows("SELECT count(*) FROM brain.payment_orders WHERE gateway_order_id = 'o_ok' "
				+ "AND created_by = ? AND status = 'CREATED'", f.portalUser)).isEqualTo(1);
	}

	@Test
	void portalDecideContractChecksTheNumber() throws Exception {
		Fixture f = fixture();
		UUID contract = seedContract(f, 1, "SENT");
		assertThat(decideContract(f, contract, 2)).isEqualTo("STALE");
		assertThat(decideContract(f, contract, 1)).isEqualTo("OK");
		assertThat(decideContract(f, contract, 1)).isEqualTo("STALE");
		assertThat(countRows("SELECT count(*) FROM brain.contracts WHERE id = ? AND status = 'ACCEPTED' "
				+ "AND decided_by_name = 'Asha'", contract)).isEqualTo(1);
	}

	private record Fixture(UUID owner, UUID org, UUID project, UUID client, UUID contact, UUID portalUser,
			UUID opportunity, UUID scope) {
	}

	private static Fixture fixture() throws SQLException {
		UUID owner = seedProfile();
		UUID org = seedOrg(owner);
		UUID project = seedProject(org, owner, "ACTIVE");
		UUID client = UUID.randomUUID();
		execute("INSERT INTO brain.clients (id, organization_id, name, status, created_by) VALUES (?, ?, 'Acme', 'ACTIVE', ?)",
				client, org, owner);
		UUID contact = UUID.randomUUID();
		execute("INSERT INTO brain.contacts (id, organization_id, client_id, name, email) VALUES (?, ?, ?, 'Asha', ?)",
				contact, org, client, "asha@example.test");
		execute("INSERT INTO brain.client_projects (organization_id, client_id, project_id, linked_by) "
				+ "VALUES (?, ?, ?, ?)", org, client, project, owner);
		UUID portalUser = seedProfile();
		execute("INSERT INTO brain.client_users (organization_id, client_id, contact_id, user_id) VALUES (?, ?, ?, ?)",
				org, client, contact, portalUser);
		UUID opportunity = UUID.randomUUID();
		execute("INSERT INTO brain.opportunities (id, organization_id, client_id, title, stage, created_by) "
				+ "VALUES (?, ?, ?, 'Website', 'OPEN', ?)", opportunity, org, client, owner);
		UUID scope = UUID.randomUUID();
		execute("INSERT INTO brain.scope_versions (id, organization_id, client_id, project_id, number, summary, stories, "
				+ "status, sent_by, decided_at) VALUES (?, ?, ?, ?, 1, 'Scope', '[]'::jsonb, 'APPROVED', ?, now())", scope,
				org, client, project, owner);
		return new Fixture(owner, org, project, client, contact, portalUser, opportunity, scope);
	}

	private static UUID seedQuotation(Fixture f) throws SQLException {
		UUID id = UUID.randomUUID();
		execute("INSERT INTO brain.quotations (id, organization_id, opportunity_id, title, currency, subtotal, tax_amount, "
				+ "total, status, created_by) VALUES (?, ?, ?, 'Quote', 'INR', 10, 0, 10, 'DRAFT', ?)", id, f.org,
				f.opportunity, f.owner);
		return id;
	}

	private static UUID seedContract(Fixture f, Integer number, String status) throws SQLException {
		UUID id = UUID.randomUUID();
		boolean draft = "DRAFT".equals(status);
		boolean decided = "ACCEPTED".equals(status) || "CHANGES_REQUESTED".equals(status);
		execute("INSERT INTO brain.contracts (id, organization_id, client_id, project_id, scope_version_id, number, title, "
				+ "currency, ownership_terms, confidentiality_terms, payment_terms, total, seller, buyer, status, sent_at, "
				+ "sent_by, decided_at, created_by) VALUES (?, ?, ?, ?, ?, ?, 'Build', 'INR', 'Own', 'Secret', 'Pay', 100, "
				+ (draft ? "NULL, NULL" : "'{}'::jsonb, '{}'::jsonb") + ", ?, " + (draft ? "NULL, NULL" : "now(), ?")
				+ ", " + (decided ? "now()" : "NULL") + ", ?)",
				draft ? new Object[] { id, f.org, f.client, f.project, f.scope, number, status, f.owner }
						: new Object[] { id, f.org, f.client, f.project, f.scope, number, status, f.owner, f.owner });
		return id;
	}

	private static UUID seedMilestone(Fixture f, UUID contract) throws SQLException {
		UUID id = UUID.randomUUID();
		execute("INSERT INTO brain.contract_milestones (id, organization_id, client_id, contract_id, position, title, amount) "
				+ "VALUES (?, ?, ?, ?, 1, 'Design', 100)", id, f.org, f.client, contract);
		return id;
	}

	private static UUID seedInvoice(Fixture f, String status, String number) throws SQLException {
		UUID id = UUID.randomUUID();
		boolean draft = "DRAFT".equals(status);
		execute("INSERT INTO brain.invoices (id, organization_id, client_id, project_id, number, currency, issue_date, "
				+ "due_date, subtotal, tax_amount, total, seller, buyer, status, sent_at, sent_by, created_by) "
				+ "VALUES (?, ?, ?, ?, ?, 'INR', " + (draft ? "NULL" : "current_date") + ", current_date + 15, 100, 18, 118, "
				+ (draft ? "NULL, NULL" : "'{}'::jsonb, '{}'::jsonb") + ", ?, " + (draft ? "NULL, NULL" : "now(), '"
						+ f.owner + "'") + ", ?)", id, f.org, f.client, f.project, number, status, f.owner);
		return id;
	}

	private static UUID seedMilestoneInvoice(Fixture f, UUID contract, UUID milestone) throws SQLException {
		UUID id = UUID.randomUUID();
		execute("INSERT INTO brain.invoices (id, organization_id, client_id, project_id, contract_id, milestone_id, "
				+ "currency, subtotal, tax_amount, total, status, created_by) "
				+ "VALUES (?, ?, ?, ?, ?, ?, 'INR', 100, 0, 100, 'DRAFT', ?)", id, f.org, f.client, f.project, contract,
				milestone, f.owner);
		return id;
	}

	private static void seedInvoiceLine(Fixture f, UUID invoice) throws SQLException {
		execute("INSERT INTO brain.invoice_lines (id, organization_id, client_id, invoice_id, position, description, "
				+ "quantity, unit_price, amount) VALUES (?, ?, ?, ?, 1, 'Work', 1, 100, 100)", UUID.randomUUID(), f.org,
				f.client, invoice);
	}

	private static UUID seedManualPayment(Fixture f, UUID invoice, String amount) throws SQLException {
		UUID id = UUID.randomUUID();
		execute("INSERT INTO brain.payments (id, organization_id, client_id, invoice_id, amount, method, received_on, "
				+ "recorded_by) VALUES (?, ?, ?, ?, ?, 'UPI', current_date, ?)", id, f.org, f.client, invoice,
				new BigDecimal(amount), f.owner);
		return id;
	}

	private static void seedOrder(Fixture f, UUID invoice, String gatewayOrderId, String amount) throws SQLException {
		execute("INSERT INTO brain.payment_orders (id, organization_id, client_id, invoice_id, gateway, gateway_order_id, "
				+ "amount, currency, status, created_by) VALUES (?, ?, ?, ?, 'fake', ?, ?, 'INR', 'CREATED', ?)",
				UUID.randomUUID(), f.org, f.client, invoice, gatewayOrderId, new BigDecimal(amount), f.portalUser);
	}

	private static String recordGateway(String orderId, String paymentId, String amount) throws SQLException {
		try (Connection app = appConnection()) {
			try (PreparedStatement statement = app.prepareStatement("SELECT set_config('app.current_user_id', '', false), "
					+ "set_config('app.current_org_id', '', false), set_config('app.current_client_id', '', false), "
					+ "set_config('app.current_gateway_order_id', ?, false)")) {
				statement.setString(1, orderId);
				statement.execute();
			}
			try (PreparedStatement statement = app
				.prepareStatement("SELECT brain.record_gateway_payment('fake', ?, ?)")) {
				statement.setString(1, paymentId);
				statement.setBigDecimal(2, new BigDecimal(amount));
				try (ResultSet rows = statement.executeQuery()) {
					rows.next();
					return rows.getString(1);
				}
			}
		}
	}

	private static UUID createOrder(Fixture f, UUID invoice, String gatewayOrderId, String amount) throws SQLException {
		try (Connection app = appConnection()) {
			setContext(app, f.portalUser, "", f.client.toString());
			try (PreparedStatement statement = app
				.prepareStatement("SELECT brain.portal_create_payment_order(?, 'fake', ?, ?)")) {
				statement.setObject(1, invoice);
				statement.setString(2, gatewayOrderId);
				statement.setBigDecimal(3, new BigDecimal(amount));
				try (ResultSet rows = statement.executeQuery()) {
					rows.next();
					return rows.getObject(1, UUID.class);
				}
			}
		}
	}

	private static String decideContract(Fixture f, UUID contract, int number) throws SQLException {
		try (Connection app = appConnection()) {
			setContext(app, f.portalUser, "", f.client.toString());
			try (PreparedStatement statement = app
				.prepareStatement("SELECT brain.portal_decide_contract(?, ?, true, NULL)")) {
				statement.setObject(1, contract);
				statement.setInt(2, number);
				try (ResultSet rows = statement.executeQuery()) {
					rows.next();
					return rows.getString(1);
				}
			}
		}
	}

	private static long portalCount(Fixture f, String sql) throws SQLException {
		return countAs(f.portalUser, "", f.client.toString(), sql);
	}

	private static long countAs(UUID user, String org, String client, String sql) throws SQLException {
		try (Connection app = appConnection()) {
			setContext(app, user, org, client);
			try (PreparedStatement statement = app.prepareStatement(sql); ResultSet rows = statement.executeQuery()) {
				rows.next();
				return rows.getLong(1);
			}
		}
	}

	private static void setContext(Connection app, UUID user, String org, String client) throws SQLException {
		try (PreparedStatement statement = app.prepareStatement("SELECT set_config('app.current_user_id', ?, false), "
				+ "set_config('app.current_org_id', ?, false), set_config('app.current_client_id', ?, false)")) {
			statement.setString(1, user.toString());
			statement.setString(2, org);
			statement.setString(3, client);
			statement.execute();
		}
	}

}
