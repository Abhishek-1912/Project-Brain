package com.projectbrain.platform;

import java.math.BigDecimal;
import java.time.OffsetDateTime;
import java.util.UUID;

import tools.jackson.databind.JsonNode;

/** What the console shows. Names, plans and numbers only: never project data. */
final class PlatformViews {

	private PlatformViews() {
	}

	record Me(boolean operator) {
	}

	record Usage(int members, int pendingInvites, int projects, int agentRunsThisMonth, BigDecimal storageMb,
			int integrations, BigDecimal aiCostUsdThisMonth) {
	}

	record OrganizationRow(UUID organizationId, String name, String slug, OffsetDateTime createdAt, JsonNode owners,
			String planKey, String status, OffsetDateTime trialEndsAt, JsonNode limitOverrides, long version,
			Usage usage) {
	}

	record PlanRow(String key, String name, boolean active, BigDecimal priceMonthly, BigDecimal priceYearly,
			Integer members, Integer projects, BigDecimal aiMonthlyUsd, Long aiMonthlyTokens, Integer agentRunsPerMonth,
			Integer storageMb, Integer integrations, Integer concurrentCodingRuns, long version) {
	}

	record SettingsView(boolean organizationsOpen, int trialDays, int maxTrialOrgsPerUser, long version) {
	}

	record AuditRow(UUID id, UUID actorId, String actorEmail, String action, UUID targetOrganizationId, JsonNode metadata,
			OffsetDateTime createdAt) {
	}

}
