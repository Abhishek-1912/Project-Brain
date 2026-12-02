package com.projectbrain.support;

import java.sql.SQLException;
import java.util.HashMap;
import java.util.List;
import java.util.Map;
import java.util.UUID;

import org.springframework.test.web.servlet.ResultActions;
import tools.jackson.databind.JsonNode;

/** Seeds and request bodies shared by the proposals, contracts and billing API tests. */
public abstract class CommercialApiTestBase extends CrmApiTestBase {

	protected static UUID seedOpportunity(Org o, UUID client) throws SQLException {
		UUID id = UUID.randomUUID();
		execute("INSERT INTO brain.opportunities (id, organization_id, client_id, title, stage, created_by) "
				+ "VALUES (?, ?, ?, 'Website', 'OPEN', ?)", id, o.id(), client, o.owner());
		return id;
	}

	protected static void seedBillingSettings(Org o, String taxLabel, String taxPercent) throws SQLException {
		execute("INSERT INTO brain.billing_settings (organization_id, legal_name, address, payment_instructions, "
				+ "default_tax_label, default_tax_percent, version) VALUES (?, 'Dummy Studio', '1 Test Street', "
				+ "'Bank: Dummy Bank', ?, CAST(? AS numeric), 1)", o.id(), taxLabel, taxPercent);
	}

	/** A linked project with an approved scope and an accepted contract. Returns [project, contract, milestone 1, milestone 2]. */
	protected static UUID[] seedAcceptedContract(Org o, UUID client, String status) throws SQLException {
		UUID project = seedProject(o.id(), o.owner(), "ACTIVE");
		linkProject(o, client, project);
		UUID scope = seedScope(o, client, project, 1, "APPROVED", "[]");
		UUID contract = UUID.randomUUID();
		execute("INSERT INTO brain.contracts (id, organization_id, client_id, project_id, scope_version_id, number, title, "
				+ "currency, ownership_terms, confidentiality_terms, payment_terms, total, seller, buyer, status, sent_at, sent_by, "
				+ "decided_at, created_by) VALUES (?, ?, ?, ?, ?, 1, 'Build', 'INR', 'Own', 'Secret', 'Pay', 150000, '{}', '{}', ?, "
				+ "now(), ?, CASE WHEN ? IN ('ACCEPTED', 'CHANGES_REQUESTED') THEN now() END, ?)", contract, o.id(), client, project,
				scope, status, o.owner(), status, o.owner());
		UUID first = UUID.randomUUID();
		UUID second = UUID.randomUUID();
		execute("INSERT INTO brain.contract_milestones (id, organization_id, client_id, contract_id, position, title, amount) "
				+ "VALUES (?, ?, ?, ?, 1, 'Design', 50000), (?, ?, ?, ?, 2, 'Launch', 100000)", first, o.id(), client,
				contract, second, o.id(), client, contract);
		return new UUID[] { project, contract, first, second };
	}

	protected static Map<String, Object> line(String description, String quantity, String unitPrice) {
		return Map.of("description", description, "quantity", quantity, "unitPrice", unitPrice);
	}

	protected static Map<String, Object> quotation(UUID opportunity, List<Map<String, Object>> lines) {
		Map<String, Object> body = new HashMap<>();
		body.put("opportunityId", opportunity);
		body.put("title", "Website build");
		body.put("currency", "INR");
		body.put("validUntil", "2099-12-31");
		body.put("lines", lines);
		return body;
	}

	protected JsonNode body(ResultActions result) throws Exception {
		return json.readTree(result.andReturn().getResponse().getContentAsString());
	}

	/** An AI run on the project with the given cost in US dollars, created at the given instant (ISO, UTC). */
	protected static void seedAiRun(Org o, UUID project, String costUsd, String createdAtIso) throws SQLException {
		UUID document = UUID.randomUUID();
		execute("INSERT INTO brain.requirement_documents (id, organization_id, project_id, name, media_type, size_bytes, "
				+ "sha256, extracted_text, dummy_data_confirmed, uploaded_by) "
				+ "VALUES (?, ?, ?, 'dummy.md', 'text/markdown', 5, ?, 'Dummy', true, ?)", document, o.id(), project,
				UUID.randomUUID().toString().replace("-", "").repeat(2), o.owner());
		execute("INSERT INTO brain.ai_runs (id, organization_id, project_id, document_id, run_type, status, cost_usd, "
				+ "requested_by, created_at) VALUES (?, ?, ?, ?, 'ANALYSIS', 'SUCCEEDED', CAST(? AS numeric), ?, "
				+ "CAST(? AS timestamptz))", UUID.randomUUID(), o.id(), project, document, costUsd, o.owner(), createdAtIso);
	}

	/** A knowledge answer that stores tokens only; part C prices it with the model list. */
	protected static void seedKnowledgeAnswer(Org o, UUID project, String provider, String model, long inputTokens,
			long outputTokens, String createdAtIso) throws SQLException {
		execute("INSERT INTO brain.knowledge_answers (id, organization_id, project_id, asked_by, question, found, provider, "
				+ "model, input_tokens, output_tokens, created_at) VALUES (?, ?, ?, ?, 'Q?', true, ?, ?, ?, ?, "
				+ "CAST(? AS timestamptz))", UUID.randomUUID(), o.id(), project, o.owner(), provider, model, inputTokens,
				outputTokens, createdAtIso);
	}

	/** A project linked to a new client, so it can be invoiced. Billing settings must exist (tax may be empty). */
	protected static UUID linkedProject(Org o, String clientName) throws SQLException {
		UUID client = seedClient(o, clientName);
		UUID project = seedProject(o.id(), o.owner(), "ACTIVE");
		linkProject(o, client, project);
		return project;
	}

	/** Creates and sends an invoice of one line (quantity 1) through the API. Returns the invoice id. */
	protected String sentInvoiceFor(Org o, UUID project, String currency, String price) throws Exception {
		Map<String, Object> body = new HashMap<>();
		body.put("projectId", project);
		body.put("currency", currency);
		body.put("lines", List.of(line("Work", "1", price)));
		String id = idOf(post(o.owner(), o.path("/invoices"), body));
		post(o.owner(), o.path("/invoices/" + id + "/send"), Map.of());
		return id;
	}

	/** Adds a cost entry through the API as the Owner. */
	protected void addCost(Org o, UUID project, String kind, String amount, String date) throws Exception {
		Map<String, Object> body = new HashMap<>();
		body.put("incurredOn", date);
		body.put("kind", kind);
		body.put("note", "Cost");
		body.put("amount", amount);
		post(o.owner(), o.path("/projects/" + project + "/cost-entries"), body);
	}

	/** Sets the exchange rate through the API as the Owner (the rate must not be set yet). */
	protected void setRate(Org o, String rate) throws Exception {
		put(o.owner(), o.path("/exchange-rate"), Map.of("usdToInr", rate, "version", 0));
	}

}
