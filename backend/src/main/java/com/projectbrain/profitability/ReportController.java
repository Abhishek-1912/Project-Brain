package com.projectbrain.profitability;

import java.util.List;
import java.util.UUID;

import com.projectbrain.profitability.ReportViews.MonthRow;
import com.projectbrain.profitability.ReportViews.ProjectReport;
import com.projectbrain.profitability.ReportViews.ProjectsReport;
import org.springframework.web.bind.annotation.GetMapping;
import org.springframework.web.bind.annotation.PathVariable;
import org.springframework.web.bind.annotation.RequestMapping;
import org.springframework.web.bind.annotation.RequestParam;
import org.springframework.web.bind.annotation.RestController;

@RestController
@RequestMapping("/api/v1/organizations/{orgId}/reports")
class ReportController {

	private final ReportService reports;

	ReportController(ReportService reports) {
		this.reports = reports;
	}

	@GetMapping("/projects")
	ProjectsReport projects(@PathVariable UUID orgId, @RequestParam(defaultValue = "true") boolean activeOnly) {
		return reports.projects(orgId, activeOnly);
	}

	@GetMapping("/projects/{projectId}")
	ProjectReport project(@PathVariable UUID orgId, @PathVariable UUID projectId) {
		return reports.project(orgId, projectId);
	}

	@GetMapping("/months")
	List<MonthRow> months(@PathVariable UUID orgId) {
		return reports.months(orgId);
	}

}
