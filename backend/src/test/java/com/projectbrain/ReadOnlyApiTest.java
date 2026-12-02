package com.projectbrain;

import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.jsonPath;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.status;

import java.time.Duration;
import java.time.Instant;
import java.util.Map;
import java.util.UUID;

import com.projectbrain.support.PlansApiTestBase;
import org.junit.jupiter.api.Test;
import org.springframework.test.web.servlet.ResultActions;

class ReadOnlyApiTest extends PlansApiTestBase {

	private static final String MESSAGE = "This organization's plan is not active. You can view your data but not change it. "
			+ "Ask the platform owner.";

	private void refused(ResultActions result) throws Exception {
		result.andExpect(status().isForbidden())
			.andExpect(jsonPath("$.code").value("ORGANIZATION_READ_ONLY"))
			.andExpect(jsonPath("$.detail").value(MESSAGE));
	}

	private void everyWriteIsRefused(Org o) throws Exception {
		UUID project = seedProject(o.id(), o.owner(), "ACTIVE");
		UUID role = seedJobRole(o.id(), "Dev-" + UUID.randomUUID(), true);
		refused(post(o.owner(), o.path("/projects"), Map.of("name", "New project")));
		refused(post(o.owner(), o.path("/projects/" + project + "/tasks"),
				Map.of("title", "A task", "responsibleJobRoleId", role)));
		refused(post(o.owner(), o.path("/invites"), Map.of("email", "x" + UUID.randomUUID() + "@example.com", "role", "MEMBER")));
		refused(patch(o.owner(), o.path("/settings"), Map.of("allowSelfApproval", false, "version", 0)));
		refused(post(o.owner(), o.path("/projects/" + project + "/cost-entries"),
				Map.of("incurredOn", "2026-01-05", "kind", "OTHER", "note", "Cost", "amount", "10")));
		// A write that only needs VIEW.
		refused(post(o.owner(), o.path("/projects/" + project + "/knowledge/ask"), Map.of("question", "What is this?")));
	}

	private void readsStillWork(Org o) throws Exception {
		UUID project = seedProject(o.id(), o.owner(), "ACTIVE");
		get(o.owner(), o.path("/projects")).andExpect(status().isOk());
		get(o.owner(), o.path("/projects/" + project + "/tasks")).andExpect(status().isOk());
		get(o.owner(), o.path("/subscription")).andExpect(status().isOk()).andExpect(jsonPath("$.readOnly").value(true));
	}

	@Test
	void aSuspendedOrganizationIsReadOnly() throws Exception {
		Org o = org();
		seedSubscription(o, "TEAM", "SUSPENDED", null);
		everyWriteIsRefused(o);
		readsStillWork(o);
	}

	@Test
	void aCancelledOrganizationIsReadOnly() throws Exception {
		Org o = org();
		seedSubscription(o, "TEAM", "CANCELLED", null);
		everyWriteIsRefused(o);
		readsStillWork(o);
	}

	@Test
	void anEndedTrialIsReadOnly() throws Exception {
		Org o = org();
		seedSubscription(o, "STARTER", "TRIAL", Instant.now().minus(Duration.ofDays(1)).toString());
		everyWriteIsRefused(o);
		readsStillWork(o);
	}

	@Test
	void activeTrialInternalAndNoRowAreWritable() throws Exception {
		Org active = org();
		seedSubscription(active, "TEAM", "ACTIVE", null);
		Org trial = org();
		seedSubscription(trial, "STARTER", "TRIAL", Instant.now().plus(Duration.ofDays(3)).toString());
		Org internal = org();
		seedSubscription(internal, "INTERNAL", "ACTIVE", null);
		Org none = org();
		for (Org o : new Org[] { active, trial, internal, none }) {
			post(o.owner(), o.path("/projects"), Map.of("name", "New project")).andExpect(status().isCreated());
		}
	}

}
