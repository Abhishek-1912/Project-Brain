package com.projectbrain.billing.api;

import java.math.BigDecimal;
import java.util.UUID;

/** Revenue figures for project profitability (part C). Must run inside an organization transaction. */
public interface BillingTotals {

	/**
	 * Sent, partly paid and paid invoices of the project, ignoring drafts and cancelled ones. One currency per project
	 * is assumed; with more than one, the most used currency's figures are returned.
	 */
	ProjectRevenue projectRevenue(UUID orgId, UUID projectId);

	record ProjectRevenue(String currency, BigDecimal invoicedSubtotal, BigDecimal invoicedTotal, BigDecimal received) {
	}

}
