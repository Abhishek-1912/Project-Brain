package com.projectbrain;

import static org.assertj.core.api.Assertions.assertThat;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.jsonPath;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.status;

import java.time.Duration;
import java.time.Instant;
import java.util.HashMap;
import java.util.Map;
import java.util.UUID;

import com.projectbrain.support.PlansApiTestBase;
import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.Test;
import tools.jackson.databind.JsonNode;

class PlatformConsoleApiTest extends PlansApiTestBase {

	private static final String BASE = "/api/v1/platform";

	@AfterEach
	void restore() throws Exception {
		execute("UPDATE brain.platform_settings SET organizations_open = true, trial_days = 14, max_trial_orgs_per_user = 1, version = 0");
		execute("UPDATE brain.plans SET members = 3, projects = 3, version = 0 WHERE key = 'STARTER'");
	}

	private UUID operator() throws Exception {
		UUID operator = seedProfile();
		seedOperator(operator);
		return operator;
	}

	private JsonNode row(JsonNode list, Org o) {
		for (JsonNode n : list) {
			if (n.get("organizationId").asString().equals(o.id().toString())) {
				return n;
			}
		}
		throw new AssertionError("organization not listed");
	}

	private Map<String, Object> change(String plan, String status, String trial, Map<String, Object> overrides,
			String note, long version) {
		Map<String, Object> body = new HashMap<>();
		body.put("planKey", plan);
		body.put("status", status);
		body.put("trialEndsAt", trial);
		body.put("overrides", overrides);
		body.put("note", note);
		body.put("version", version);
		return body;
	}

	@Test
	void theListShowsPlanUsageAndOwners() throws Exception {
		UUID op = operator();
		Org o = org();
		seedSubscription(o, "TEAM", "ACTIVE", null);
		seedProject(o.id(), o.owner(), "ACTIVE");
		seedProject(o.id(), o.owner(), "ACTIVE");
		JsonNode r = row(body(get(op, BASE + "/organizations").andExpect(status().isOk())), o);
		assertThat(r.get("planKey").asString()).isEqualTo("TEAM");
		assertThat(r.get("status").asString()).isEqualTo("ACTIVE");
		assertThat(r.get("usage").get("projects").asInt()).isEqualTo(2);
		assertThat(r.get("usage").get("members").asInt()).isEqualTo(4);
		assertThat(r.get("owners").size()).isEqualTo(1);
		assertThat(r.get("owners").get(0).get("email").asString()).isEqualTo(emailOf(o.owner()));
		assertThat(countRows("SELECT count(*) FROM brain.platform_audit_events WHERE actor_id = ? "
				+ "AND action = 'PLATFORM_ORGANIZATIONS_VIEWED'", op)).isEqualTo(1);
	}

	@Test
	void filtersByStatusAndPlan() throws Exception {
		UUID op = operator();
		Org a = org();
		seedSubscription(a, "TEAM", "SUSPENDED", null);
		Org b = org();
		seedSubscription(b, "BUSINESS", "ACTIVE", null);
		JsonNode suspended = body(get(op, BASE + "/organizations?status=SUSPENDED"));
		assertThat(suspended.toString()).contains(a.id().toString()).doesNotContain(b.id().toString());
		JsonNode business = body(get(op, BASE + "/organizations?plan=BUSINESS"));
		assertThat(business.toString()).contains(b.id().toString()).doesNotContain(a.id().toString());
	}

	@Test
	void changingASubscriptionIsVersionCheckedAndAuditedWithoutTheNoteInTheCustomersLog() throws Exception {
		UUID op = operator();
		Org o = org();
		seedSubscription(o, "STARTER", "TRIAL", Instant.now().minus(Duration.ofDays(1)).toString());
		long version = row(body(get(op, BASE + "/organizations")), o).get("version").asLong();
		String trial = Instant.now().plus(Duration.ofDays(20)).toString();
		put(op, BASE + "/organizations/" + o.id() + "/subscription",
				change("TEAM", "ACTIVE", trial, Map.of("projects", 99), "Paid by bank transfer", version))
			.andExpect(status().isNoContent());
		put(op, BASE + "/organizations/" + o.id() + "/subscription",
				change("TEAM", "ACTIVE", trial, Map.of(), "late", version)).andExpect(status().isConflict());
		JsonNode r = row(body(get(op, BASE + "/organizations")), o);
		assertThat(r.get("planKey").asString()).isEqualTo("TEAM");
		assertThat(r.get("limitOverrides").get("projects").asInt()).isEqualTo(99);
		assertThat(r.get("version").asLong()).isEqualTo(version + 1);
		assertThat(countRows("SELECT count(*) FROM brain.audit_events WHERE organization_id = ? AND action = 'PLAN_CHANGED' "
				+ "AND metadata ->> 'source' = 'PLATFORM' AND metadata::text NOT LIKE '%bank transfer%'", o.id()))
			.isEqualTo(1);
		assertThat(countRows("SELECT count(*) FROM brain.platform_audit_events WHERE target_organization_id = ? "
				+ "AND action = 'PLATFORM_SUBSCRIPTION_CHANGED' AND metadata::text NOT LIKE '%bank transfer%'", o.id()))
			.isEqualTo(1);
		// The change took effect: an ended trial was read-only and is writable now.
		get(o.owner(), o.path("/subscription")).andExpect(jsonPath("$.readOnly").value(false));
	}

	@Test
	void invalidSubscriptionValuesAreRefused() throws Exception {
		UUID op = operator();
		Org o = org();
		seedSubscription(o, "TEAM", "ACTIVE", null);
		put(op, BASE + "/organizations/" + o.id() + "/subscription", change("NOPE", "ACTIVE", null, Map.of(), null, 0))
			.andExpect(status().isUnprocessableContent());
		put(op, BASE + "/organizations/" + o.id() + "/subscription", change("TEAM", "WRONG", null, Map.of(), null, 0))
			.andExpect(status().isUnprocessableContent());
		put(op, BASE + "/organizations/" + o.id() + "/subscription",
				change("TEAM", "ACTIVE", null, Map.of("unknown", 1), null, 0)).andExpect(status().isUnprocessableContent());
		put(op, BASE + "/organizations/" + o.id() + "/subscription",
				change("TEAM", "ACTIVE", null, Map.of("projects", -1), null, 0)).andExpect(status().isUnprocessableContent());
		put(op, BASE + "/organizations/" + o.id() + "/subscription", change("TEAM", "TRIAL", null, Map.of(), null, 0))
			.andExpect(status().isUnprocessableContent());
		put(op, BASE + "/organizations/" + o.id() + "/subscription",
				change("TEAM", "ACTIVE", null, Map.of("projects", 0.5), null, 0)).andExpect(status().isUnprocessableContent());
		put(op, BASE + "/organizations/" + UUID.randomUUID() + "/subscription", change("TEAM", "ACTIVE", null, Map.of(), null, 0))
			.andExpect(status().isNotFound());
	}

	@Test
	void editingAPlanChangesWhatItsOrganizationsAreAllowed() throws Exception {
		UUID op = operator();
		Org o = org();
		seedSubscription(o, "STARTER", "ACTIVE", null);
		JsonNode plans = body(get(op, BASE + "/plans").andExpect(status().isOk()));
		JsonNode starter = null;
		for (JsonNode p : plans) {
			if (p.get("key").asString().equals("STARTER")) {
				starter = p;
			}
		}
		assertThat(starter).isNotNull();
		post(o.owner(), o.path("/projects"), Map.of("name", "A")).andExpect(status().isCreated());
		Map<String, Object> edit = new HashMap<>();
		edit.put("name", "Starter");
		edit.put("active", true);
		edit.put("priceMonthly", "999");
		edit.put("members", 3);
		edit.put("projects", 1);
		edit.put("aiMonthlyUsd", "5.00");
		edit.put("aiMonthlyTokens", 2000000);
		edit.put("agentRunsPerMonth", 50);
		edit.put("storageMb", 500);
		edit.put("integrations", 1);
		edit.put("concurrentCodingRuns", 1);
		edit.put("version", starter.get("version").asLong());
		put(op, BASE + "/plans/STARTER", edit).andExpect(status().isNoContent());
		post(o.owner(), o.path("/projects"), Map.of("name", "B")).andExpect(status().isConflict());
		put(op, BASE + "/plans/STARTER", edit).andExpect(status().isConflict());
		edit.put("version", starter.get("version").asLong() + 1);
		edit.put("members", -1);
		put(op, BASE + "/plans/STARTER", edit).andExpect(status().isUnprocessableContent());
	}

	@Test
	void settingsAreBoundsCheckedAndAudited() throws Exception {
		UUID op = operator();
		long version = body(get(op, BASE + "/settings").andExpect(status().isOk())).get("version").asLong();
		put(op, BASE + "/settings", Map.of("organizationsOpen", true, "trialDays", 0, "maxTrialOrgsPerUser", 1, "version", version))
			.andExpect(status().isUnprocessableContent());
		put(op, BASE + "/settings", Map.of("organizationsOpen", true, "trialDays", 366, "maxTrialOrgsPerUser", 1, "version", version))
			.andExpect(status().isUnprocessableContent());
		put(op, BASE + "/settings", Map.of("organizationsOpen", true, "trialDays", 14, "maxTrialOrgsPerUser", 0, "version", version))
			.andExpect(status().isUnprocessableContent());
		put(op, BASE + "/settings", Map.of("organizationsOpen", false, "trialDays", 30, "maxTrialOrgsPerUser", 2, "version", version))
			.andExpect(status().isNoContent());
		put(op, BASE + "/settings", Map.of("organizationsOpen", false, "trialDays", 30, "maxTrialOrgsPerUser", 2, "version", version))
			.andExpect(status().isConflict());
		get(op, BASE + "/settings").andExpect(jsonPath("$.organizationsOpen").value(false))
			.andExpect(jsonPath("$.trialDays").value(30));
		assertThat(countRows("SELECT count(*) FROM brain.platform_audit_events WHERE actor_id = ? "
				+ "AND action = 'PLATFORM_SETTINGS_CHANGED'", op)).isEqualTo(1);
		JsonNode audit = body(get(op, BASE + "/audit?limit=5").andExpect(status().isOk()));
		assertThat(audit.get(0).get("action").asString()).isEqualTo("PLATFORM_SETTINGS_CHANGED");
	}

	@Test
	void movingATrialOrganizationToActiveMakesItWritable() throws Exception {
		UUID op = operator();
		Org o = org();
		seedSubscription(o, "STARTER", "TRIAL", Instant.now().minus(Duration.ofDays(2)).toString());
		post(o.owner(), o.path("/projects"), Map.of("name", "A")).andExpect(status().isForbidden());
		long version = row(body(get(op, BASE + "/organizations")), o).get("version").asLong();
		put(op, BASE + "/organizations/" + o.id() + "/subscription", change("STARTER", "ACTIVE", null, Map.of(), null, version))
			.andExpect(status().isNoContent());
		post(o.owner(), o.path("/projects"), Map.of("name", "A")).andExpect(status().isCreated());
	}

}
