package com.projectbrain;

import static org.hamcrest.Matchers.hasSize;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.get;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.jsonPath;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.status;

import java.util.UUID;

import com.projectbrain.support.TeamApiTestBase;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.test.context.SpringBootTest;
import org.springframework.boot.webmvc.test.autoconfigure.AutoConfigureMockMvc;
import org.springframework.test.context.TestPropertySource;
import org.springframework.test.web.servlet.MockMvc;
import org.springframework.test.web.servlet.ResultActions;

/** The testing sign-offs waiting for a person, shown on My reviews. */
@SpringBootTest
@AutoConfigureMockMvc
@TestPropertySource(properties = { "SUPABASE_URL=http://127.0.0.1:1", "APP_CORS_ALLOWED_ORIGINS=http://localhost:5173" })
class TestingQueueApiTest extends TeamApiTestBase {

	@Autowired
	private MockMvc mvc;

	@Test
	void qaRoleHoldersSeeTasksWaitingForSignOff() throws Exception {
		Fixture f = fixture();

		queue(f, f.tester).andExpect(jsonPath("$.items", hasSize(1)))
			.andExpect(jsonPath("$.totalItems").value(1))
			.andExpect(jsonPath("$.items[0].task.title").value("Add login"))
			.andExpect(jsonPath("$.items[0].task.status").value("IN_TESTING"))
			.andExpect(jsonPath("$.items[0].projectName").isNotEmpty())
			.andExpect(jsonPath("$.items[0].roundNumber").value(2))
			.andExpect(jsonPath("$.items[0].submittedAt").isNotEmpty());
		queue(f, f.author).andExpect(jsonPath("$.items", hasSize(0)));
		// With a role holder, the Owner is not asked.
		queue(f, f.owner).andExpect(jsonPath("$.items", hasSize(0)));
	}

	@Test
	void theOwnerIsAskedWhenNobodyHoldsTheQaRole() throws Exception {
		Fixture f = fixture();
		execute("DELETE FROM brain.project_job_roles WHERE user_id = ?", f.tester);
		queue(f, f.owner).andExpect(jsonPath("$.items", hasSize(1)));
		queue(f, f.tester).andExpect(jsonPath("$.items", hasSize(0)));
	}

	@Test
	void theSubmitterIsLeftOutUnlessSelfApprovalIsOn() throws Exception {
		Fixture f = fixture();
		execute("DELETE FROM brain.project_job_roles WHERE user_id = ?", f.tester);
		assignJobRole(f.org, f.project, f.author, f.qaRole, f.owner);
		execute("UPDATE brain.organizations SET allow_self_approval = false WHERE id = ?", f.org);
		queue(f, f.author).andExpect(jsonPath("$.items", hasSize(0)));
		queue(f, f.owner).andExpect(jsonPath("$.items", hasSize(1)));

		execute("UPDATE brain.organizations SET allow_self_approval = true WHERE id = ?", f.org);
		queue(f, f.author).andExpect(jsonPath("$.items", hasSize(1)));
	}

	@Test
	void archivedProjectsAndOtherStatusesAreLeftOut() throws Exception {
		Fixture f = fixture();
		execute("UPDATE brain.projects SET status = 'ARCHIVED' WHERE id = ?", f.project);
		queue(f, f.tester).andExpect(jsonPath("$.items", hasSize(0)));
		execute("UPDATE brain.projects SET status = 'ACTIVE' WHERE id = ?", f.project);
		execute("UPDATE brain.tasks SET status = 'IN_REVIEW' WHERE id = ?", f.task);
		queue(f, f.tester).andExpect(jsonPath("$.items", hasSize(0)));
	}

	@Test
	void anOrganizationWithoutAQaRoleHasAnEmptyQueue() throws Exception {
		Fixture f = fixture();
		execute("UPDATE brain.job_roles SET active = false WHERE id = ?", f.qaRole);
		queue(f, f.owner).andExpect(jsonPath("$.items", hasSize(0))).andExpect(jsonPath("$.totalItems").value(0));
	}

	private ResultActions queue(Fixture f, UUID user) throws Exception {
		return mvc.perform(get(ORGS + "/" + f.org + "/reviews/testing").with(as(user))).andExpect(status().isOk());
	}

	private record Fixture(UUID owner, UUID author, UUID tester, UUID org, UUID project, UUID task, UUID qaRole) {
	}

	private static Fixture fixture() throws Exception {
		UUID owner = seedProfile();
		UUID org = seedOrg(owner);
		UUID author = seedMember(org, "MEMBER");
		UUID tester = seedMember(org, "MEMBER");
		UUID role = seedJobRole(org, "Backend", true);
		UUID qaRole = seedJobRole(org, "QA", true);
		UUID project = seedProject(org, owner, "ACTIVE");
		assignJobRole(org, project, tester, qaRole, owner);
		UUID task = UUID.randomUUID();
		execute("INSERT INTO brain.tasks (id, organization_id, project_id, title, status, created_by, "
				+ "responsible_job_role_id) VALUES (?, ?, ?, 'Add login', 'IN_TESTING', ?, ?)", task, org, project, owner,
				role);
		execute("INSERT INTO brain.task_reviews (id, organization_id, project_id, task_id, task_version, action, "
				+ "actor_id, job_role_id) VALUES (?, ?, ?, ?, 0, 'SUBMITTED', ?, ?)", UUID.randomUUID(), org, project,
				task, author, role);
		execute("INSERT INTO brain.test_rounds (id, organization_id, project_id, task_id, round_number, status) "
				+ "VALUES (?, ?, ?, ?, 1, 'FAILED')", UUID.randomUUID(), org, project, task);
		execute("INSERT INTO brain.test_rounds (id, organization_id, project_id, task_id, round_number, status) "
				+ "VALUES (?, ?, ?, ?, 2, 'OPEN')", UUID.randomUUID(), org, project, task);
		return new Fixture(owner, author, tester, org, project, task, qaRole);
	}

}
