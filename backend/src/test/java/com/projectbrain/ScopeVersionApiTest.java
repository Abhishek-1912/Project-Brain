package com.projectbrain;

import static org.assertj.core.api.Assertions.assertThat;
import static org.hamcrest.Matchers.hasSize;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.jsonPath;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.status;

import java.util.ArrayList;
import java.util.HashMap;
import java.util.List;
import java.util.Map;
import java.util.UUID;
import java.util.concurrent.Callable;
import java.util.concurrent.ExecutorService;
import java.util.concurrent.Executors;
import java.util.concurrent.Future;

import com.projectbrain.support.CrmApiTestBase;
import org.junit.jupiter.api.Test;

class ScopeVersionApiTest extends CrmApiTestBase {

	private record Fixture(Org o, UUID client, UUID project, UUID manager, UUID pmRole, UUID story, UUID asha) {

		String team(String rest) {
			return o.path(rest);
		}

		String versions() {
			return o.path("/projects/" + project + "/scope-versions");
		}

		String decide(String versionId) {
			return "/api/v1/portal/clients/" + client + "/scope-versions/" + versionId + "/decision";
		}

	}

	private static Fixture fixture() throws Exception {
		Org o = org();
		UUID client = seedClient(o, "Acme");
		UUID project = seedProject(o.id(), o.owner(), "ACTIVE");
		linkProject(o, client, project);
		UUID pmRole = seedJobRole(o.id(), "Project Manager", true);
		assignJobRole(o.id(), project, o.member(), pmRole, o.owner());
		UUID story = seedStory(o, project, "Book a table", "APPROVED");
		return new Fixture(o, client, project, o.member(), pmRole, story, seedPortalUser(o, client, "Asha"));
	}

	@Test
	void theProjectManagerSendsAFrozenCopy() throws Exception {
		Fixture f = fixture();
		UUID converted = seedStory(f.o(), f.project(), "Pay online", "CONVERTED");
		seedStory(f.o(), f.project(), "Draft idea", "DRAFT");
		post(f.o().admin(), f.versions(), send("Phase one", f.story())).andExpect(status().isForbidden())
			.andExpect(jsonPath("$.detail").value("Only the project's Project Manager can send scope."));
		post(f.o().owner(), f.versions(), send("Phase one", f.story())).andExpect(status().isForbidden());

		post(f.manager(), f.versions(), send("Phase one", f.story(), converted)).andExpect(status().isCreated())
			.andExpect(jsonPath("$.number").value(1))
			.andExpect(jsonPath("$.status").value("SENT"))
			.andExpect(jsonPath("$.stories", hasSize(2)))
			.andExpect(jsonPath("$.stories[0].title").value("Book a table"))
			.andExpect(jsonPath("$.stories[0].acceptanceCriteria[0]").value("Booking is saved"));

		execute("UPDATE brain.story_drafts SET title = 'Changed later' WHERE id = ?", f.story());
		get(f.o().viewer(), f.versions()).andExpect(status().isOk())
			.andExpect(jsonPath("$.hasPortalAccess").value(true))
			.andExpect(jsonPath("$.versions[0].stories[0].title").value("Book a table"));
		assertThat(audits(f.o(), "SCOPE_VERSION_SENT")).isEqualTo(1);
		assertThat(auditsMentioning(f.o(), "Phase one")).isZero();
	}

	@Test
	void theScopeFormListsTheProjectsApprovedStories() throws Exception {
		Fixture f = fixture();
		seedStory(f.o(), f.project(), "Pay online", "CONVERTED");
		seedStory(f.o(), f.project(), "Draft idea", "DRAFT");
		get(f.o().viewer(), f.versions() + "/stories").andExpect(status().isOk())
			.andExpect(jsonPath("$", hasSize(2)))
			.andExpect(jsonPath("$[0].title").isNotEmpty())
			.andExpect(jsonPath("$[0].priority").value("HIGH"));
		get(f.o().outsider(), f.versions() + "/stories").andExpect(status().isNotFound());
	}

	@Test
	void theOwnerSendsWhenNobodyHoldsTheRole() throws Exception {
		Fixture f = fixture();
		execute("DELETE FROM brain.project_job_roles WHERE project_id = ?", f.project());
		post(f.o().owner(), f.versions(), send("Scope", f.story())).andExpect(status().isCreated());
	}

	@Test
	void sendingNeedsTheRoleALinkedClientAndApprovedStories() throws Exception {
		Fixture f = fixture();
		UUID draft = seedStory(f.o(), f.project(), "Draft", "DRAFT");
		post(f.manager(), f.versions(), send("Scope")).andExpect(status().isUnprocessableContent())
			.andExpect(jsonPath("$.detail").value("Choose at least one approved story."));
		post(f.manager(), f.versions(), send("Scope", draft)).andExpect(status().isUnprocessableContent())
			.andExpect(jsonPath("$.detail").value("Choose at least one approved story."));
		post(f.manager(), f.versions(), send(" ", f.story())).andExpect(status().isUnprocessableContent());

		execute("DELETE FROM brain.client_projects WHERE project_id = ?", f.project());
		post(f.manager(), f.versions(), send("Scope", f.story())).andExpect(status().isConflict())
			.andExpect(jsonPath("$.detail").value("Link this project to a client first."));

		linkProject(f.o(), f.client(), f.project());
		execute("UPDATE brain.job_roles SET active = false WHERE id = ?", f.pmRole());
		post(f.manager(), f.versions(), send("Scope", f.story())).andExpect(status().isConflict())
			.andExpect(jsonPath("$.detail").value("Add a Project Manager job role to the organization first."));
	}

	@Test
	void sendingAgainWithdrawsTheOpenVersion() throws Exception {
		Fixture f = fixture();
		String first = idOf(post(f.manager(), f.versions(), send("One", f.story())));
		post(f.manager(), f.versions(), send("Two", f.story())).andExpect(jsonPath("$.number").value(2));
		get(f.manager(), f.versions()).andExpect(jsonPath("$.versions[1].id").value(first))
			.andExpect(jsonPath("$.versions[1].status").value("WITHDRAWN"));
		decide(f, f.asha(), first, "APPROVE", 1, null).andExpect(status().isConflict())
			.andExpect(jsonPath("$.detail").value("This scope changed. Reload to see the latest version."));

		post(f.o().viewer(), f.team("/scope-versions/" + first + "/withdraw"), Map.of())
			.andExpect(status().isForbidden());
		assertThat(audits(f.o(), "SCOPE_VERSION_WITHDRAWN")).isEqualTo(1);
	}

	@Test
	void theClientApprovesOrAsksForChanges() throws Exception {
		Fixture f = fixture();
		String one = idOf(post(f.manager(), f.versions(), send("One", f.story())));
		decide(f, f.asha(), one, "REQUEST_CHANGES", 1, " ").andExpect(status().isUnprocessableContent())
			.andExpect(jsonPath("$.detail").value("Say what needs to change."));
		decide(f, f.asha(), one, "APPROVE", 2, null).andExpect(status().isConflict());
		decide(f, f.asha(), one, "REQUEST_CHANGES", 1, "Add a waitlist").andExpect(status().isOk())
			.andExpect(jsonPath("$.status").value("CHANGES_REQUESTED"))
			.andExpect(jsonPath("$.decidedByName").value("Asha"))
			.andExpect(jsonPath("$.decisionComment").value("Add a waitlist"));
		decide(f, f.asha(), one, "APPROVE", 1, null).andExpect(status().isConflict());

		String two = idOf(post(f.manager(), f.versions(), send("Two", f.story())));
		decide(f, f.asha(), two, "APPROVE", 2, null).andExpect(status().isOk())
			.andExpect(jsonPath("$.status").value("APPROVED"));
		assertThat(countRows("SELECT count(*) FROM brain.audit_events WHERE organization_id = ? AND actor_id = ? "
				+ "AND action IN ('SCOPE_APPROVED', 'SCOPE_CHANGES_REQUESTED') AND metadata ->> 'source' = 'PORTAL'",
				f.o().id(), f.asha())).isEqualTo(2);
		assertThat(auditsMentioning(f.o(), "waitlist")).isZero();
	}

	@Test
	void theTeamCannotDecideForTheClient() throws Exception {
		Fixture f = fixture();
		String one = idOf(post(f.manager(), f.versions(), send("One", f.story())));
		decide(f, f.o().owner(), one, "APPROVE", 1, null).andExpect(status().isNotFound());
		decide(f, f.manager(), one, "APPROVE", 1, null).andExpect(status().isNotFound());
		execute("DELETE FROM brain.client_projects WHERE project_id = ?", f.project());
		decide(f, f.asha(), one, "APPROVE", 1, null).andExpect(status().isNotFound());
		get(f.manager(), f.versions()).andExpect(jsonPath("$.versions", hasSize(1)));
	}

	@Test
	void twoContactsDecidingAtOnceSaveOneDecision() throws Exception {
		Fixture f = fixture();
		UUID ravi = seedPortalUser(f.o(), f.client(), "Ravi");
		String one = idOf(post(f.manager(), f.versions(), send("One", f.story())));
		ExecutorService pool = Executors.newFixedThreadPool(2);
		try {
			List<Callable<Integer>> calls = new ArrayList<>();
			for (UUID person : List.of(f.asha(), ravi)) {
				calls.add(() -> decide(f, person, one, "APPROVE", 1, null).andReturn().getResponse().getStatus());
			}
			List<Integer> statuses = new ArrayList<>();
			for (Future<Integer> result : pool.invokeAll(calls)) {
				statuses.add(result.get());
			}
			assertThat(statuses).containsExactlyInAnyOrder(200, 409);
		}
		finally {
			pool.shutdown();
		}
	}

	private org.springframework.test.web.servlet.ResultActions decide(Fixture f, UUID person, String version,
			String decision, int number, String comment) throws Exception {
		Map<String, Object> body = new HashMap<>();
		body.put("decision", decision);
		body.put("number", number);
		body.put("comment", comment);
		return post(person, f.decide(version), body);
	}

	private static Map<String, Object> send(String summary, UUID... stories) {
		return Map.of("summary", summary, "storyIds", List.of(stories));
	}

}
