package com.projectbrain.profitability;

import java.math.BigDecimal;
import java.time.YearMonth;
import java.time.ZoneId;
import java.util.ArrayList;
import java.util.Comparator;
import java.util.HashMap;
import java.util.HashSet;
import java.util.List;
import java.util.Map;
import java.util.Optional;
import java.util.Set;
import java.util.UUID;

import com.projectbrain.agent.api.AiCosts;
import com.projectbrain.agent.api.AiCosts.AiCostRow;
import com.projectbrain.billing.api.BillingReports;
import com.projectbrain.billing.api.BillingReports.MonthlyReceivedRow;
import com.projectbrain.billing.api.BillingReports.MonthlyRevenueRow;
import com.projectbrain.billing.api.BillingReports.ProjectRevenueRow;
import com.projectbrain.crm.api.ClientDirectory;
import com.projectbrain.organization.api.OrgTx;
import com.projectbrain.organization.api.Permission;
import com.projectbrain.profitability.CostEntryStore.KindSum;
import com.projectbrain.profitability.CostEntryStore.MonthSum;
import com.projectbrain.profitability.EstimateStore.Estimate;
import com.projectbrain.profitability.ReportViews.CostLine;
import com.projectbrain.profitability.ReportViews.MonthRow;
import com.projectbrain.profitability.ReportViews.ProjectReport;
import com.projectbrain.profitability.ReportViews.ProjectRow;
import com.projectbrain.profitability.ReportViews.ProjectsReport;
import com.projectbrain.profitability.ReportViews.Revenue;
import com.projectbrain.project.api.ProjectLookup;
import com.projectbrain.project.api.ProjectLookup.ProjectName;
import com.projectbrain.project.api.ProjectStatus;
import com.projectbrain.shared.web.NotFoundException;
import org.springframework.stereotype.Service;

/**
 * Profitability reports, calculated live each time they are opened: revenue from billing, AI cost from the usage
 * records, cost entries and estimates from this module. Owner and Admin only.
 */
@Service
class ReportService {

	private static final ZoneId INDIA = ZoneId.of("Asia/Kolkata");

	private static final String[] KINDS = { "DEVELOPER", "INFRASTRUCTURE", "AI", "OTHER" };

	private final CostEntryStore costs;

	private final EstimateStore estimates;

	private final ExchangeRateStore rates;

	private final BillingReports billing;

	private final AiCosts aiCosts;

	private final ProjectLookup projects;

	private final ClientDirectory clients;

	private final OrgTx orgTx;

	ReportService(CostEntryStore costs, EstimateStore estimates, ExchangeRateStore rates, BillingReports billing,
			AiCosts aiCosts, ProjectLookup projects, ClientDirectory clients, OrgTx orgTx) {
		this.costs = costs;
		this.estimates = estimates;
		this.rates = rates;
		this.billing = billing;
		this.aiCosts = aiCosts;
		this.projects = projects;
		this.clients = clients;
		this.orgTx = orgTx;
	}

	ProjectsReport projects(UUID orgId, boolean activeOnly) {
		return orgTx.inOrg(orgId, Permission.MANAGE_COMMERCIAL, () -> {
			Snapshot s = snapshot(orgId);
			Set<UUID> ids = new HashSet<>(s.revenue.keySet());
			s.kindSums.keySet().forEach(ids::add);
			s.estimates.keySet().forEach(ids::add);
			s.ai.keySet().forEach(ids::add);
			List<Figures> shown = new ArrayList<>();
			for (ProjectName project : s.projects.values()) {
				if (!ids.contains(project.id()) || (activeOnly && project.status() != ProjectStatus.ACTIVE)) {
					continue;
				}
				shown.add(figures(s, project));
			}
			List<Figures> usable = shown.stream().filter(f -> f.unavailable.isEmpty())
				.sorted(Comparator.comparing((Figures f) -> f.marginInvoiced.amount()).reversed()
					.thenComparing(f -> f.project.name().toLowerCase()))
				.toList();
			List<Figures> unavailable = shown.stream().filter(f -> f.unavailable.isPresent())
				.sorted(Comparator.comparing(f -> f.project.name().toLowerCase()))
				.toList();
			List<ProjectRow> rows = new ArrayList<>();
			usable.forEach(f -> rows.add(row(s, f)));
			unavailable.forEach(f -> rows.add(row(s, f)));
			return new ProjectsReport(ProfitabilityText.rate(s.rate.orElse(null)), rows);
		});
	}

	ProjectReport project(UUID orgId, UUID projectId) {
		return orgTx.inOrg(orgId, Permission.MANAGE_COMMERCIAL, () -> {
			Snapshot s = snapshot(orgId);
			ProjectName project = s.projects.get(projectId);
			if (project == null) {
				throw new NotFoundException("Not found.");
			}
			Figures f = figures(s, project);
			Estimate estimate = s.estimates.getOrDefault(projectId, Estimate.NONE);
			List<CostLine> lines = new ArrayList<>();
			for (String kind : KINDS) {
				BigDecimal estimated = switch (kind) {
					case "DEVELOPER" -> estimate.developer();
					case "INFRASTRUCTURE" -> estimate.infrastructure();
					case "AI" -> estimate.ai();
					default -> null;
				};
				BigDecimal actual = switch (kind) {
					case "DEVELOPER" -> f.developer;
					case "INFRASTRUCTURE" -> f.infrastructure;
					case "AI" -> f.aiRupees.orElse(f.aiUsd.signum() > 0 ? null : BigDecimal.ZERO);
					default -> f.other;
				};
				BigDecimal difference = estimated != null && actual != null ? actual.subtract(estimated) : null;
				boolean over = estimated != null && actual != null && actual.compareTo(estimated) > 0;
				lines.add(new CostLine(kind, ProfitabilityText.money(estimated), ProfitabilityText.money(actual),
						ProfitabilityText.money(difference), over));
			}
			ProjectRow row = row(s, f);
			return new ProjectReport(project.id(), project.name(), project.status().name(),
					s.clientNames.get(project.id()),
					f.revenueHidden ? new Revenue(f.currency, null, null, null)
							: new Revenue(f.currency, ProfitabilityText.money(f.invoiced),
									ProfitabilityText.money(f.receivedInclTax), ProfitabilityText.money(f.receivedExTax)),
					lines, ProfitabilityText.usd(f.aiUsd), ProfitabilityText.rate(s.rate.orElse(null)),
					ProfitabilityText.money(f.actualCost), row.marginInvoiced(), row.marginInvoicedPercent(),
					row.marginReceived(), row.marginReceivedPercent(), row.marginUnavailable());
		});
	}

	List<MonthRow> months(UUID orgId) {
		return orgTx.inOrg(orgId, Permission.MANAGE_COMMERCIAL, () -> {
			YearMonth now = YearMonth.now(INDIA);
			YearMonth first = now.minusMonths(11);
			Optional<BigDecimal> rate = rates.rate(orgId);
			Map<YearMonth, BigDecimal> revenue = new HashMap<>();
			Map<YearMonth, Integer> otherCurrency = new HashMap<>();
			for (MonthlyRevenueRow r : billing.invoicedByMonth(orgId, first, now)) {
				if ("INR".equals(r.currency())) {
					revenue.merge(r.month(), r.invoicedSubtotal(), BigDecimal::add);
				}
				else {
					otherCurrency.merge(r.month(), r.invoiceCount(), Integer::sum);
				}
			}
			Map<YearMonth, BigDecimal> received = new HashMap<>();
			for (MonthlyReceivedRow r : billing.receivedByMonth(orgId, first, now)) {
				if ("INR".equals(r.currency())) {
					received.merge(r.month(), r.received(), BigDecimal::add);
				}
			}
			Map<YearMonth, BigDecimal> entries = new HashMap<>();
			for (MonthSum m : costs.sumsByMonth(orgId, first.atDay(1), now.plusMonths(1).atDay(1))) {
				entries.merge(m.month(), m.total(), BigDecimal::add);
			}
			Map<YearMonth, BigDecimal> aiUsd = new HashMap<>();
			Map<YearMonth, BigDecimal> aiRupees = new HashMap<>();
			for (AiCostRow r : aiCosts.costByProjectAndMonth(orgId)) {
				aiUsd.merge(r.month(), r.costUsd(), BigDecimal::add);
				rate.ifPresent(x -> aiRupees.merge(r.month(), ReportMath.aiRupees(r.costUsd(), x), BigDecimal::add));
			}
			List<MonthRow> rows = new ArrayList<>();
			for (int i = 0; i < 12; i++) {
				YearMonth month = now.minusMonths(i);
				BigDecimal rev = revenue.getOrDefault(month, BigDecimal.ZERO);
				BigDecimal cost = entries.getOrDefault(month, BigDecimal.ZERO).add(aiRupees.getOrDefault(month, BigDecimal.ZERO));
				boolean noRate = aiUsd.getOrDefault(month, BigDecimal.ZERO).signum() > 0 && rate.isEmpty();
				// Costs of projects billed in another currency are still in the cost column, so a result would be wrong.
				boolean otherCurrencyLeftOut = otherCurrency.getOrDefault(month, 0) > 0;
				String unavailable = noRate ? ReportMath.NO_RATE : otherCurrencyLeftOut ? ReportMath.OTHER_CURRENCY : null;
				rows.add(new MonthRow(month.toString(), ProfitabilityText.money(rev), ProfitabilityText.money(cost),
						unavailable != null ? null : ProfitabilityText.money(rev.subtract(cost)), unavailable,
						ProfitabilityText.money(received.getOrDefault(month, BigDecimal.ZERO)),
						otherCurrency.getOrDefault(month, 0)));
			}
			return rows;
		});
	}

	/** Everything the project reports need, loaded in a fixed number of queries. */
	private Snapshot snapshot(UUID orgId) {
		Snapshot s = new Snapshot();
		s.rate = rates.rate(orgId);
		projects.names(orgId).forEach(p -> s.projects.put(p.id(), p));
		s.clientNames = clients.clientNamesByProject(orgId);
		billing.revenueByProject(orgId).forEach(r -> s.revenue.put(r.projectId(), r));
		for (KindSum k : costs.sumsByProjectAndKind(orgId)) {
			s.kindSums.computeIfAbsent(k.projectId(), id -> new HashMap<>()).merge(k.kind(), k.total(), BigDecimal::add);
		}
		s.estimates = estimates.all(orgId);
		for (AiCostRow r : aiCosts.costByProjectAndMonth(orgId)) {
			s.ai.computeIfAbsent(r.projectId(), id -> new ArrayList<>()).add(r);
		}
		return s;
	}

	private static Figures figures(Snapshot s, ProjectName project) {
		Figures f = new Figures();
		f.project = project;
		ProjectRevenueRow revenue = s.revenue.get(project.id());
		f.currency = revenue == null ? "INR" : revenue.currency();
		f.invoiced = revenue == null ? BigDecimal.ZERO : revenue.invoicedSubtotal();
		f.receivedInclTax = revenue == null ? BigDecimal.ZERO : revenue.received();
		f.receivedExTax = revenue == null ? BigDecimal.ZERO : revenue.receivedExTax();
		Map<String, BigDecimal> sums = s.kindSums.getOrDefault(project.id(), Map.of());
		f.developer = sums.getOrDefault("DEVELOPER", BigDecimal.ZERO);
		f.infrastructure = sums.getOrDefault("INFRASTRUCTURE", BigDecimal.ZERO);
		f.other = sums.getOrDefault("OTHER", BigDecimal.ZERO);
		f.aiUsd = BigDecimal.ZERO;
		BigDecimal rupees = BigDecimal.ZERO;
		for (AiCostRow r : s.ai.getOrDefault(project.id(), List.of())) {
			f.aiUsd = f.aiUsd.add(r.costUsd());
			if (s.rate.isPresent()) {
				rupees = rupees.add(ReportMath.aiRupees(r.costUsd(), s.rate.get()));
			}
		}
		f.aiRupees = s.rate.isPresent() ? Optional.of(rupees) : Optional.empty();
		f.revenueHidden = revenue != null && revenue.mixedCurrencies();
		f.actualCost = f.developer.add(f.infrastructure).add(f.other).add(f.aiRupees.orElse(BigDecimal.ZERO));
		f.unavailable = ReportMath.unavailable(revenue == null ? null : revenue.currency(),
				revenue != null && revenue.mixedCurrencies(), f.aiUsd.signum() > 0, s.rate);
		if (f.unavailable.isEmpty()) {
			f.marginInvoiced = ReportMath.margin(f.invoiced, f.actualCost);
			f.marginReceived = ReportMath.margin(f.receivedExTax, f.actualCost);
		}
		return f;
	}

	private static ProjectRow row(Snapshot s, Figures f) {
		String percentInvoiced = f.marginInvoiced == null ? null : ProfitabilityText.money(f.marginInvoiced.percent());
		String percentReceived = f.marginReceived == null ? null : ProfitabilityText.money(f.marginReceived.percent());
		return new ProjectRow(f.project.id(), f.project.name(), f.project.status().name(),
				s.clientNames.get(f.project.id()), f.currency, f.revenueHidden ? null : ProfitabilityText.money(f.invoiced),
				f.revenueHidden ? null : ProfitabilityText.money(f.receivedExTax), ProfitabilityText.money(f.actualCost),
				f.marginInvoiced == null ? null : ProfitabilityText.money(f.marginInvoiced.amount()), percentInvoiced,
				f.marginReceived == null ? null : ProfitabilityText.money(f.marginReceived.amount()), percentReceived,
				f.unavailable.orElse(null));
	}

	private static final class Snapshot {

		Optional<BigDecimal> rate = Optional.empty();

		final Map<UUID, ProjectName> projects = new java.util.LinkedHashMap<>();

		Map<UUID, String> clientNames = Map.of();

		final Map<UUID, ProjectRevenueRow> revenue = new HashMap<>();

		final Map<UUID, Map<String, BigDecimal>> kindSums = new HashMap<>();

		Map<UUID, Estimate> estimates = Map.of();

		final Map<UUID, List<AiCostRow>> ai = new HashMap<>();

	}

	private static final class Figures {

		ProjectName project;

		String currency;

		BigDecimal invoiced;

		BigDecimal receivedInclTax;

		BigDecimal receivedExTax;

		BigDecimal developer;

		BigDecimal infrastructure;

		BigDecimal other;

		BigDecimal aiUsd;

		Optional<BigDecimal> aiRupees;

		BigDecimal actualCost;

		Optional<String> unavailable;

		ReportMath.Margin marginInvoiced;

		ReportMath.Margin marginReceived;

		/** More than one invoice currency: the revenue figures would be partial, so they are not shown. */
		boolean revenueHidden;

	}

}
