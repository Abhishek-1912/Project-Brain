package com.projectbrain.profitability;

import java.util.List;
import java.util.UUID;

/** What the report routes return. Money is sent as strings with 2 decimals; absent values are null. */
final class ReportViews {

	private ReportViews() {
	}

	record ProjectsReport(String rate, List<ProjectRow> rows) {
	}

	record ProjectRow(UUID projectId, String name, String status, String clientName, String currency,
			String revenueInvoiced, String revenueReceived, String actualCost, String marginInvoiced,
			String marginInvoicedPercent, String marginReceived, String marginReceivedPercent, String marginUnavailable) {
	}

	record ProjectReport(UUID projectId, String name, String status, String clientName, Revenue revenue,
			List<CostLine> costs, String aiCostUsd, String rate, String actualCostTotal, String marginInvoiced,
			String marginInvoicedPercent, String marginReceived, String marginReceivedPercent, String marginUnavailable) {
	}

	/** Invoiced is before tax. Received is the amount paid (tax included); receivedExTax has the tax taken out. */
	record Revenue(String currency, String invoiced, String received, String receivedExTax) {
	}

	record CostLine(String kind, String estimated, String actual, String difference, boolean overEstimate) {
	}

	record MonthRow(String month, String revenueInvoiced, String actualCost, String result, String resultUnavailable,
			String receivedInclTax, int otherCurrencyInvoices) {
	}

}
