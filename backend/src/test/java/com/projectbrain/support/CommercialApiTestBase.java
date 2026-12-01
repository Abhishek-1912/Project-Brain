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

}
