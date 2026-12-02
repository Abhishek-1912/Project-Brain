package com.projectbrain.billing;

import java.math.BigDecimal;
import java.time.LocalDate;
import java.time.YearMonth;
import java.util.ArrayList;
import java.util.Comparator;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.UUID;

import com.projectbrain.billing.api.BillingReports;
import org.springframework.jdbc.core.simple.JdbcClient;
import org.springframework.stereotype.Component;

@Component
class BillingReportsImpl implements BillingReports {

	private static final String COUNTED = "status IN ('SENT', 'PARTLY_PAID', 'PAID')";

	private final JdbcClient jdbc;

	BillingReportsImpl(JdbcClient jdbc) {
		this.jdbc = jdbc;
	}

	@Override
	public List<ProjectRevenueRow> revenueByProject(UUID orgId) {
		record Group(UUID projectId, String currency, int invoices, BigDecimal subtotal, BigDecimal total,
				BigDecimal received, BigDecimal receivedExTax) {
		}
		List<Group> groups = jdbc.sql("""
				SELECT project_id, currency, count(*) AS invoices, sum(subtotal) AS subtotal, sum(total) AS total,
				       sum(amount_paid) AS received,
				       sum(CASE WHEN total > 0 THEN round(amount_paid * subtotal / total, 2) ELSE 0 END) AS received_ex_tax
				FROM brain.invoices WHERE organization_id = :orgId AND %s GROUP BY project_id, currency
				""".formatted(COUNTED))
			.param("orgId", orgId)
			.query((row, n) -> new Group(row.getObject("project_id", UUID.class), row.getString("currency"),
					row.getInt("invoices"), row.getBigDecimal("subtotal"), row.getBigDecimal("total"),
					row.getBigDecimal("received"), row.getBigDecimal("received_ex_tax")))
			.list();
		Map<UUID, List<Group>> byProject = new LinkedHashMap<>();
		groups.forEach(g -> byProject.computeIfAbsent(g.projectId(), k -> new ArrayList<>()).add(g));
		List<ProjectRevenueRow> rows = new ArrayList<>();
		byProject.forEach((projectId, list) -> {
			Group best = list.stream()
				.max(Comparator.comparingInt(Group::invoices).thenComparing(Group::currency, Comparator.reverseOrder()))
				.orElseThrow();
			rows.add(new ProjectRevenueRow(projectId, best.currency(), best.subtotal(), best.total(), best.received(),
					best.receivedExTax(), list.size() > 1));
		});
		return rows;
	}

	@Override
	public List<MonthlyRevenueRow> invoicedByMonth(UUID orgId, YearMonth from, YearMonth to) {
		return jdbc.sql("""
				SELECT to_char(issue_date, 'YYYY-MM') AS month, currency, sum(subtotal) AS subtotal, count(*) AS invoices
				FROM brain.invoices
				WHERE organization_id = :orgId AND %s AND issue_date >= :start AND issue_date < :end
				GROUP BY month, currency ORDER BY month, currency
				""".formatted(COUNTED))
			.param("orgId", orgId)
			.param("start", start(from))
			.param("end", end(to))
			.query((row, n) -> new MonthlyRevenueRow(YearMonth.parse(row.getString("month")), row.getString("currency"),
					row.getBigDecimal("subtotal"), row.getInt("invoices")))
			.list();
	}

	@Override
	public List<MonthlyReceivedRow> receivedByMonth(UUID orgId, YearMonth from, YearMonth to) {
		return jdbc.sql("""
				SELECT to_char(p.received_on, 'YYYY-MM') AS month, i.currency, sum(p.amount) AS received
				FROM brain.payments p
				JOIN brain.invoices i ON i.organization_id = p.organization_id AND i.id = p.invoice_id
				WHERE p.organization_id = :orgId AND p.voided_at IS NULL AND i.%s
				  AND p.received_on >= :start AND p.received_on < :end
				GROUP BY month, i.currency ORDER BY month, i.currency
				""".formatted(COUNTED))
			.param("orgId", orgId)
			.param("start", start(from))
			.param("end", end(to))
			.query((row, n) -> new MonthlyReceivedRow(YearMonth.parse(row.getString("month")), row.getString("currency"),
					row.getBigDecimal("received")))
			.list();
	}

	private static LocalDate start(YearMonth month) {
		return month.atDay(1);
	}

	private static LocalDate end(YearMonth month) {
		return month.plusMonths(1).atDay(1);
	}

}
