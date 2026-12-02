package com.projectbrain.platform;

import java.math.BigDecimal;
import java.time.OffsetDateTime;
import java.util.List;
import java.util.UUID;

import com.projectbrain.platform.PlatformViews.AuditRow;
import com.projectbrain.platform.PlatformViews.Me;
import com.projectbrain.platform.PlatformViews.OrganizationRow;
import com.projectbrain.platform.PlatformViews.PlanRow;
import com.projectbrain.platform.PlatformViews.SettingsView;
import jakarta.validation.Valid;
import jakarta.validation.constraints.NotBlank;
import jakarta.validation.constraints.NotNull;
import jakarta.validation.constraints.Size;
import org.springframework.http.HttpStatus;
import org.springframework.web.bind.annotation.GetMapping;
import org.springframework.web.bind.annotation.PathVariable;
import org.springframework.web.bind.annotation.PutMapping;
import org.springframework.web.bind.annotation.RequestBody;
import org.springframework.web.bind.annotation.RequestMapping;
import org.springframework.web.bind.annotation.RequestParam;
import org.springframework.web.bind.annotation.ResponseStatus;
import org.springframework.web.bind.annotation.RestController;
import tools.jackson.databind.JsonNode;

/** The platform console. Every route answers 404 to anyone who is not a platform operator. */
@RestController
@RequestMapping("/api/v1/platform")
class PlatformController {

	private final PlatformService service;

	PlatformController(PlatformService service) {
		this.service = service;
	}

	@GetMapping("/me")
	Me me() {
		return new Me(service.me());
	}

	@GetMapping("/organizations")
	List<OrganizationRow> organizations(@RequestParam(required = false) String status,
			@RequestParam(required = false) String plan) {
		return service.organizations(status, plan);
	}

	@PutMapping("/organizations/{orgId}/subscription")
	@ResponseStatus(HttpStatus.NO_CONTENT)
	void updateSubscription(@PathVariable UUID orgId, @Valid @RequestBody SubscriptionChange body) {
		service.updateSubscription(orgId, body.planKey(), body.status(), body.trialEndsAt(), body.overrides(),
				body.note(), body.version());
	}

	@GetMapping("/plans")
	List<PlanRow> plans() {
		return service.plans();
	}

	@PutMapping("/plans/{key}")
	@ResponseStatus(HttpStatus.NO_CONTENT)
	void updatePlan(@PathVariable String key, @Valid @RequestBody PlanChange body) {
		service.updatePlan(key, new PlanRow(key, body.name(), body.active(), body.priceMonthly(), body.priceYearly(),
				body.members(), body.projects(), body.aiMonthlyUsd(), body.aiMonthlyTokens(), body.agentRunsPerMonth(),
				body.storageMb(), body.integrations(), body.concurrentCodingRuns(), body.version()), body.version());
	}

	@GetMapping("/settings")
	SettingsView settings() {
		return service.settings();
	}

	@PutMapping("/settings")
	@ResponseStatus(HttpStatus.NO_CONTENT)
	void updateSettings(@Valid @RequestBody SettingsChange body) {
		service.updateSettings(body.organizationsOpen(), body.trialDays(), body.maxTrialOrgsPerUser(), body.version());
	}

	@GetMapping("/audit")
	List<AuditRow> audit(@RequestParam(defaultValue = "100") int limit) {
		return service.audit(limit);
	}

	record SubscriptionChange(@NotBlank String planKey, @NotBlank String status, OffsetDateTime trialEndsAt,
			JsonNode overrides, @Size(max = 500) String note, @NotNull Long version) {
	}

	record PlanChange(@NotBlank @Size(max = 60) String name, @NotNull Boolean active, BigDecimal priceMonthly,
			BigDecimal priceYearly, Integer members, Integer projects, BigDecimal aiMonthlyUsd, Long aiMonthlyTokens,
			Integer agentRunsPerMonth, Integer storageMb, Integer integrations, Integer concurrentCodingRuns,
			@NotNull Long version) {
	}

	record SettingsChange(@NotNull Boolean organizationsOpen, @NotNull Integer trialDays,
			@NotNull Integer maxTrialOrgsPerUser, @NotNull Long version) {
	}

}
