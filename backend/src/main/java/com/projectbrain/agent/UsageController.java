package com.projectbrain.agent;

import java.math.BigDecimal;
import java.util.List;
import java.util.UUID;

import com.projectbrain.agent.BudgetService.Budget;
import com.projectbrain.agent.BudgetService.UsageReport;
import com.projectbrain.agent.api.ModelInfo;
import com.projectbrain.agent.api.ModelPricing;
import com.projectbrain.organization.api.OrgTx;
import com.projectbrain.organization.api.Permission;
import jakarta.validation.Valid;
import jakarta.validation.constraints.DecimalMax;
import jakarta.validation.constraints.DecimalMin;
import jakarta.validation.constraints.Digits;
import jakarta.validation.constraints.Max;
import jakarta.validation.constraints.Min;
import jakarta.validation.constraints.NotNull;
import org.springframework.web.bind.annotation.GetMapping;
import org.springframework.web.bind.annotation.PathVariable;
import org.springframework.web.bind.annotation.PutMapping;
import org.springframework.web.bind.annotation.RequestBody;
import org.springframework.web.bind.annotation.RequestMapping;
import org.springframework.web.bind.annotation.RestController;

@RestController
@RequestMapping("/api/v1/organizations/{orgId}")
class UsageController {

	private final BudgetService budgets;

	private final ModelPricing pricing;

	private final OrgTx orgTx;

	UsageController(BudgetService budgets, ModelPricing pricing, OrgTx orgTx) {
		this.budgets = budgets;
		this.pricing = pricing;
		this.orgTx = orgTx;
	}

	@GetMapping("/usage")
	UsageReport usage(@PathVariable UUID orgId) {
		return budgets.report(orgId);
	}

	@PutMapping("/budget")
	Budget updateBudget(@PathVariable UUID orgId, @Valid @RequestBody BudgetRequest request) {
		return budgets.update(orgId,
				new Budget(request.monthlyLimitUsd(), request.monthlyTokenLimit(), request.warnPercent()));
	}

	@GetMapping("/ai-models")
	List<ModelInfo> models(@PathVariable UUID orgId) {
		return orgTx.inOrg(orgId, Permission.VIEW, pricing::all);
	}

	record BudgetRequest(
			@NotNull @DecimalMin("0") @DecimalMax("100000") @Digits(integer = 6, fraction = 2) BigDecimal monthlyLimitUsd,
			@NotNull @Min(0) @Max(10_000_000_000L) Long monthlyTokenLimit,
			@NotNull @Min(1) @Max(100) Integer warnPercent) {
	}

}
