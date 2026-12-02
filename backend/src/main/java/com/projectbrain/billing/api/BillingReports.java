package com.projectbrain.billing.api;

import java.math.BigDecimal;
import java.time.YearMonth;
import java.util.List;
import java.util.UUID;

/**
 * Revenue reads for project profitability. Each method is a fixed number of queries, never one per project, and must
 * run inside an organization transaction. Only sent, partly paid and paid invoices count; drafts and cancelled
 * invoices never do.
 */
public interface BillingReports {

	/**
	 * One row per project that has revenue. When a project has invoices in more than one currency the row carries the
	 * most used currency's figures and {@code mixedCurrencies} is true. {@code receivedExTax} is the sum over invoices of
	 * {@code amountPaid × subtotal ÷ total}, so tax is not counted as revenue.
	 */
	List<ProjectRevenueRow> revenueByProject(UUID orgId);

	/** Invoiced subtotal (before tax) per month of the invoice issue date and currency, both months included. */
	List<MonthlyRevenueRow> invoicedByMonth(UUID orgId, YearMonth from, YearMonth to);

	/** Payments not voided, tax included, per month of the received date and invoice currency. */
	List<MonthlyReceivedRow> receivedByMonth(UUID orgId, YearMonth from, YearMonth to);

	record ProjectRevenueRow(UUID projectId, String currency, BigDecimal invoicedSubtotal, BigDecimal invoicedTotal,
			BigDecimal received, BigDecimal receivedExTax, boolean mixedCurrencies) {
	}

	record MonthlyRevenueRow(YearMonth month, String currency, BigDecimal invoicedSubtotal, int invoiceCount) {
	}

	record MonthlyReceivedRow(YearMonth month, String currency, BigDecimal received) {
	}

}
