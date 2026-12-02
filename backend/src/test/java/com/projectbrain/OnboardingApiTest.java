package com.projectbrain;

import static org.assertj.core.api.Assertions.assertThat;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.jsonPath;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.status;

import java.time.Duration;
import java.time.Instant;
import java.util.Map;
import java.util.UUID;

import com.projectbrain.support.PlansApiTestBase;
import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.Test;
import tools.jackson.databind.JsonNode;

class OnboardingApiTest extends PlansApiTestBase {

	@AfterEach
	void restoreSettings() throws Exception {
		execute("UPDATE brain.platform_settings SET organizations_open = true, trial_days = 14, max_trial_orgs_per_user = 1");
	}

	private org.springframework.test.web.servlet.ResultActions create(UUID user) throws Exception {
		return post(user, ORGS, Map.of("name", "Co", "slug", "co-" + UUID.randomUUID().toString().substring(0, 8)));
	}

	private String createOk(UUID user) throws Exception {
		return idOf(create(user).andExpect(status().isCreated()));
	}

	@Test
	void theFirstOrganizationIsATrialAndTheCreatorIsOwner() throws Exception {
		UUID user = seedProfile();
		String id = createOk(user);
		assertThat(queryString("SELECT status FROM brain.organization_subscriptions WHERE organization_id = ?::uuid", id))
			.isEqualTo("TRIAL");
		assertThat(queryString("SELECT role FROM brain.organization_members WHERE organization_id = ?::uuid AND user_id = ?",
				id, user)).isEqualTo("OWNER");
	}

	@Test
	void theSecondTrialIsRefused() throws Exception {
		UUID user = seedProfile();
		createOk(user);
		create(user).andExpect(status().isConflict()).andExpect(jsonPath("$.code").value("TRIAL_LIMIT"));
	}

	@Test
	void aSuspendedOrCancelledTrialStillCounts() throws Exception {
		UUID user = seedProfile();
		String id = createOk(user);
		execute("UPDATE brain.organization_subscriptions SET status = 'CANCELLED' WHERE organization_id = ?::uuid", id);
		create(user).andExpect(status().isConflict()).andExpect(jsonPath("$.code").value("TRIAL_LIMIT"));
	}

	@Test
	void twoCreationsAtOnceMakeOnlyOneTrial() throws Exception {
		UUID user = seedProfile();
		java.util.concurrent.ExecutorService pool = java.util.concurrent.Executors.newFixedThreadPool(2);
		try {
			java.util.List<java.util.concurrent.Callable<Integer>> calls = new java.util.ArrayList<>();
			for (int i = 0; i < 2; i++) {
				calls.add(() -> create(user).andReturn().getResponse().getStatus());
			}
			java.util.List<Integer> codes = new java.util.ArrayList<>();
			for (java.util.concurrent.Future<Integer> f : pool.invokeAll(calls)) {
				codes.add(f.get());
			}
			assertThat(codes).containsExactlyInAnyOrder(201, 409);
		}
		finally {
			pool.shutdownNow();
		}
	}

	@Test
	void anEndedTrialStillCountsButAnActiveOrganizationDoesNot() throws Exception {
		UUID user = seedProfile();
		String id = createOk(user);
		execute("UPDATE brain.organization_subscriptions SET trial_ends_at = now() - interval '1 day' WHERE organization_id = ?::uuid", id);
		create(user).andExpect(status().isConflict()).andExpect(jsonPath("$.code").value("TRIAL_LIMIT"));
		execute("UPDATE brain.organization_subscriptions SET status = 'ACTIVE' WHERE organization_id = ?::uuid", id);
		createOk(user);
	}

	@Test
	void closedOrganizationsRefuseANormalUserButNotAnOperator() throws Exception {
		UUID user = seedProfile();
		UUID operator = seedProfile();
		seedOperator(operator);
		execute("UPDATE brain.platform_settings SET organizations_open = false");
		create(user).andExpect(status().isForbidden()).andExpect(jsonPath("$.code").value("ORGANIZATIONS_CLOSED"));
		createOk(operator);
	}

	@Test
	void anOperatorIsExemptFromTheTrialLimit() throws Exception {
		UUID operator = seedProfile();
		seedOperator(operator);
		createOk(operator);
		createOk(operator);
	}

	@Test
	void changingTrialDaysChangesTheNewTrial() throws Exception {
		execute("UPDATE brain.platform_settings SET trial_days = 30");
		String id = createOk(seedProfile());
		JsonNode s = body(get(seedOwnerOf(id), ORGS + "/" + id + "/subscription").andExpect(status().isOk()));
		Instant ends = Instant.parse(s.get("trialEndsAt").asString());
		assertThat(Duration.between(Instant.now(), ends).toDays()).isBetween(29L, 30L);
	}

	private UUID seedOwnerOf(String orgId) throws Exception {
		return UUID.fromString(queryString("SELECT user_id::text FROM brain.organization_members WHERE organization_id = ?::uuid AND role = 'OWNER'", orgId));
	}

}
