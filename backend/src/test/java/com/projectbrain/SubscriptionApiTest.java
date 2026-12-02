package com.projectbrain;

import static org.assertj.core.api.Assertions.assertThat;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.jsonPath;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.status;

import java.time.Duration;
import java.time.Instant;
import java.util.Map;
import java.util.UUID;

import com.projectbrain.support.PlansApiTestBase;
import org.junit.jupiter.api.Test;
import tools.jackson.databind.JsonNode;

class SubscriptionApiTest extends PlansApiTestBase {

	private JsonNode limit(JsonNode subscription, String key) {
		for (JsonNode l : subscription.get("limits")) {
			if (l.get("limit").asString().equals(key)) {
				return l;
			}
		}
		throw new AssertionError("no limit " + key);
	}

	@Test
	void anOrganizationCreatedThroughTheApiStartsAFourteenDayTrial() throws Exception {
		UUID user = seedProfile();
		String id = idOf(post(user, ORGS, Map.of("name", "Trial Co", "slug", "trial-" + UUID.randomUUID().toString().substring(0, 8)))
			.andExpect(status().isCreated()));
		JsonNode s = body(get(user, ORGS + "/" + id + "/subscription").andExpect(status().isOk()));
		assertThat(s.get("planKey").asString()).isEqualTo("STARTER");
		assertThat(s.get("status").asString()).isEqualTo("TRIAL");
		assertThat(s.get("effectiveStatus").asString()).isEqualTo("TRIAL");
		assertThat(s.get("readOnly").asBoolean()).isFalse();
		Instant ends = Instant.parse(s.get("trialEndsAt").asString());
		assertThat(Duration.between(Instant.now(), ends).toHours()).isBetween(13L * 24, 14L * 24 + 1);
	}

	@Test
	void anOrganizationWithNoRowReportsInternalAndUnlimited() throws Exception {
		Org o = org();
		get(o.member(), o.path("/subscription")).andExpect(status().isOk())
			.andExpect(jsonPath("$.planKey").value("INTERNAL"))
			.andExpect(jsonPath("$.status").value("ACTIVE"))
			.andExpect(jsonPath("$.readOnly").value(false))
			.andExpect(jsonPath("$.limits[?(@.limit == 'projects')].max").value(org.hamcrest.Matchers.contains((Object) null)));
	}

	@Test
	void aTrialPastItsDateIsReadOnly() throws Exception {
		Org o = org();
		seedSubscription(o, "STARTER", "TRIAL", Instant.now().minus(Duration.ofDays(1)).toString());
		get(o.owner(), o.path("/subscription")).andExpect(jsonPath("$.status").value("TRIAL"))
			.andExpect(jsonPath("$.effectiveStatus").value("TRIAL_ENDED"))
			.andExpect(jsonPath("$.readOnly").value(true));
		seedSubscription(o, "TEAM", "SUSPENDED", null);
		get(o.owner(), o.path("/subscription")).andExpect(jsonPath("$.effectiveStatus").value("SUSPENDED"))
			.andExpect(jsonPath("$.readOnly").value(true));
	}

	@Test
	void usageNumbersMatchWhatWasCreated() throws Exception {
		Org o = org();
		seedSubscription(o, "STARTER", "ACTIVE", null);
		UUID project = seedProject(o.id(), o.owner(), "ACTIVE");
		seedProject(o.id(), o.owner(), "ACTIVE");
		seedProject(o.id(), o.owner(), "ARCHIVED");
		seedDocument(o, project, 1048576);
		JsonNode s = body(get(o.owner(), o.path("/subscription")).andExpect(status().isOk()));
		assertThat(limit(s, "projects").get("used").asInt()).isEqualTo(2);
		assertThat(limit(s, "projects").get("max").asInt()).isEqualTo(3);
		assertThat(limit(s, "members").get("used").asInt()).isEqualTo(4);
		assertThat(limit(s, "storageMb").get("used").asInt()).isEqualTo(1);
		assertThat(limit(s, "storageMb").get("max").asInt()).isEqualTo(500);
		assertThat(limit(s, "integrations").get("used").asInt()).isZero();
		assertThat(limit(s, "aiMonthlyUsd").get("max").asString()).isEqualTo("5.00");
	}

	@Test
	void anOverrideReplacesALimitAndNullMeansUnlimited() throws Exception {
		Org o = org();
		seedSubscription(o, "STARTER", "ACTIVE", null);
		setOverrides(o, "{\"projects\": 7, \"members\": null}");
		JsonNode s = body(get(o.owner(), o.path("/subscription")));
		assertThat(limit(s, "projects").get("max").asInt()).isEqualTo(7);
		assertThat(limit(s, "members").get("max").isNull()).isTrue();
		assertThat(limit(s, "storageMb").get("max").asInt()).isEqualTo(500);
	}

	@Test
	void anyMemberReadsItAndAStrangerDoesNot() throws Exception {
		Org o = org();
		for (UUID user : new UUID[] { o.owner(), o.admin(), o.member(), o.viewer() }) {
			get(user, o.path("/subscription")).andExpect(status().isOk());
		}
		get(o.outsider(), o.path("/subscription")).andExpect(status().isNotFound());
	}

}
