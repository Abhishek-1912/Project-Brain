package com.projectbrain;

import static org.assertj.core.api.Assertions.assertThat;
import static org.springframework.security.test.web.servlet.request.SecurityMockMvcRequestPostProcessors.jwt;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.jsonPath;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.status;

import java.util.ArrayList;
import java.util.List;
import java.util.Map;
import java.util.UUID;
import java.util.concurrent.Callable;
import java.util.concurrent.ExecutorService;
import java.util.concurrent.Executors;
import java.util.concurrent.Future;

import com.projectbrain.support.PlansApiTestBase;
import org.junit.jupiter.api.Test;
import org.springframework.http.MediaType;
import org.springframework.test.web.servlet.ResultActions;

class MemberProjectLimitsApiTest extends PlansApiTestBase {

	private static String message(String what, int max) {
		return "Your plan allows " + max + " " + what + ". Ask the platform owner to change your plan.";
	}

	private Org limited(String overridesJson) throws Exception {
		Org o = org();
		seedSubscription(o, "STARTER", "ACTIVE", null);
		setOverrides(o, overridesJson);
		return o;
	}

	private ResultActions invite(Org o, String email) throws Exception {
		return post(o.owner(), o.path("/invites"), Map.of("email", email, "role", "MEMBER"));
	}

	private static String email() {
		return "p" + UUID.randomUUID() + "@example.com";
	}

	@Test
	void invitesCountMembersPlusPendingInvites() throws Exception {
		Org o = limited("{\"members\": 5}"); // org() seeds 4 members
		invite(o, email()).andExpect(status().isCreated());
		invite(o, email()).andExpect(status().isConflict())
			.andExpect(jsonPath("$.code").value("PLAN_LIMIT_REACHED"))
			.andExpect(jsonPath("$.detail").value(message("members", 5)))
			.andExpect(jsonPath("$.limit").value("members"))
			.andExpect(jsonPath("$.used").value(5));
	}

	@Test
	void acceptingAPendingInviteAtTheLimitStillWorks() throws Exception {
		Org o = limited("{\"members\": 5}");
		String email = email();
		String token = json.readTree(invite(o, email).andExpect(status().isCreated()).andReturn().getResponse()
			.getContentAsString()).get("token").asString();
		UUID user = UUID.randomUUID();
		mvc.perform(org.springframework.test.web.servlet.request.MockMvcRequestBuilders.post("/api/v1/invites/accept")
			.with(jwt().jwt(t -> t.subject(user.toString()).claim("email", email)))
			.contentType(MediaType.APPLICATION_JSON)
			.content("{\"token\":\"" + token + "\"}")).andExpect(status().isOk());
	}

	@Test
	void projectsAreRefusedAtTheLimitArchivingFreesASlotAndUnarchivingChecksAgain() throws Exception {
		Org o = limited("{\"projects\": 2}");
		String first = idOf(post(o.owner(), o.path("/projects"), Map.of("name", "One")).andExpect(status().isCreated()));
		post(o.owner(), o.path("/projects"), Map.of("name", "Two")).andExpect(status().isCreated());
		post(o.owner(), o.path("/projects"), Map.of("name", "Three")).andExpect(status().isConflict())
			.andExpect(jsonPath("$.detail").value(message("projects", 2)))
			.andExpect(jsonPath("$.used").value(2));
		patch(o.owner(), o.path("/projects/" + first), Map.of("status", "ARCHIVED", "version", 0)).andExpect(status().isOk());
		post(o.owner(), o.path("/projects"), Map.of("name", "Three")).andExpect(status().isCreated());
		patch(o.owner(), o.path("/projects/" + first), Map.of("status", "ACTIVE", "version", 1))
			.andExpect(status().isConflict())
			.andExpect(jsonPath("$.code").value("PLAN_LIMIT_REACHED"));
	}

	@Test
	void lowerLimitsRemoveNothingAndOnlyBlockTheNextOne() throws Exception {
		Org o = limited("{\"projects\": 5}");
		for (int i = 0; i < 3; i++) {
			post(o.owner(), o.path("/projects"), Map.of("name", "P" + i)).andExpect(status().isCreated());
		}
		setOverrides(o, "{\"projects\": 1}");
		get(o.owner(), o.path("/projects")).andExpect(jsonPath("$.items.length()").value(3));
		post(o.owner(), o.path("/projects"), Map.of("name", "More")).andExpect(status().isConflict());
	}

	@Test
	void internalIsNeverRefused() throws Exception {
		Org o = org();
		seedSubscription(o, "INTERNAL", "ACTIVE", null);
		for (int i = 0; i < 6; i++) {
			post(o.owner(), o.path("/projects"), Map.of("name", "P" + i)).andExpect(status().isCreated());
		}
	}

	@Test
	void twoProjectsAtOnceForTheLastSlotLetExactlyOneIn() throws Exception {
		Org o = limited("{\"projects\": 1}");
		ExecutorService pool = Executors.newFixedThreadPool(2);
		try {
			List<Callable<Integer>> calls = new ArrayList<>();
			for (int i = 0; i < 2; i++) {
				String name = "Race" + i;
				calls.add(() -> post(o.owner(), o.path("/projects"), Map.of("name", name)).andReturn().getResponse()
					.getStatus());
			}
			List<Integer> codes = new ArrayList<>();
			for (Future<Integer> f : pool.invokeAll(calls)) {
				codes.add(f.get());
			}
			assertThat(codes).containsExactlyInAnyOrder(201, 409);
		}
		finally {
			pool.shutdownNow();
		}
	}

}
