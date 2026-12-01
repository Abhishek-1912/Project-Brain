package com.projectbrain;

import static com.projectbrain.support.GitHubTestSupport.GITHUB;
import static org.assertj.core.api.Assertions.assertThat;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.patch;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.post;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.jsonPath;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.status;

import java.util.UUID;

import com.projectbrain.support.GitHubTestSupport;
import com.projectbrain.support.TeamApiTestBase;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.test.context.SpringBootTest;
import org.springframework.boot.webmvc.test.autoconfigure.AutoConfigureMockMvc;
import org.springframework.http.MediaType;
import org.springframework.test.context.DynamicPropertyRegistry;
import org.springframework.test.context.DynamicPropertySource;
import org.springframework.test.context.TestPropertySource;
import org.springframework.test.web.servlet.MockMvc;
import org.springframework.test.web.servlet.ResultActions;

/** Where testing sits in the task flow: submissions, withdrawal, approval and the testing settings. */
@SpringBootTest
@AutoConfigureMockMvc
@TestPropertySource(properties = { "SUPABASE_URL=http://127.0.0.1:1", "APP_CORS_ALLOWED_ORIGINS=http://localhost:5173",
		"projectbrain.worker.watchdog-enabled=false", "projectbrain.github.watch-enabled=false" })
class TestingFlowTest extends TeamApiTestBase {

	private static final String HEAD = "abc1234";

	@Autowired
	private MockMvc mvc;

	@DynamicPropertySource
	static void github(DynamicPropertyRegistry registry) {
		GitHubTestSupport.register(registry);
	}

	@BeforeEach
	void reset() {
		GITHUB.clear();
		GitHubTestSupport.privateRepository("acme", "shop", 42);
		GITHUB.on("GET", "/repos/acme/shop/pulls/5", 200, pull(HEAD))
			.on("POST", "/repos/acme/shop/statuses/" + HEAD, 201, "{}");
	}

	@Test
	void codeWorkGoesToTestingWithAFirstRound() throws Exception {
		Fixture f = fixture();
		UUID task = seedTask(f, "IN_PROGRESS", "CODE_CHANGE", "TASK", null);

		submit(f, task).andExpect(status().isOk()).andExpect(jsonPath("$.status").value("IN_TESTING"));

		assertThat(countRows("SELECT count(*) FROM brain.test_rounds WHERE task_id = ? AND round_number = 1 "
				+ "AND status = 'OPEN'", task)).isEqualTo(1);
		assertThat(countRows("SELECT count(*) FROM brain.audit_events WHERE entity_id = ? "
				+ "AND action = 'TASK_TESTING_STARTED'", task)).isEqualTo(1);
		assertThat(countRows("SELECT count(*) FROM brain.task_reviews WHERE task_id = ? AND action = 'SUBMITTED'", task))
			.isEqualTo(1);
	}

	@Test
	void theFirstRoundStartsAtThePullRequestHead() throws Exception {
		Fixture f = fixture();
		UUID task = seedTask(f, "IN_PROGRESS", "CODE_CHANGE", "TASK", null);
		seedPullRequest(f, task, HEAD);

		submit(f, task).andExpect(jsonPath("$.status").value("IN_TESTING"));

		assertThat(countRows("SELECT count(*) FROM brain.test_rounds WHERE task_id = ? AND tested_sha = ? "
				+ "AND start_sha = ?", task, HEAD, HEAD)).isEqualTo(1);
	}

	@Test
	void textWorkSkipsTestingByDefault() throws Exception {
		Fixture f = fixture();
		UUID task = seedTask(f, "IN_PROGRESS", "PLAN", "TASK", null);
		submit(f, task).andExpect(jsonPath("$.status").value("IN_REVIEW"));
		assertThat(countRows("SELECT count(*) FROM brain.test_rounds WHERE task_id = ?", task)).isZero();
	}

	@Test
	void textWorkWithTestingOnGoesToTesting() throws Exception {
		Fixture f = fixture();
		UUID task = seedTask(f, "IN_PROGRESS", "PLAN", "TASK", null);
		execute("UPDATE brain.tasks SET testing_mode = 'ON' WHERE id = ?", task);
		submit(f, task).andExpect(jsonPath("$.status").value("IN_TESTING"));
	}

	@Test
	void codeWorkWithTestingOffSkipsIt() throws Exception {
		Fixture f = fixture();
		UUID task = seedTask(f, "IN_PROGRESS", "CODE_CHANGE", "TASK", null);
		execute("UPDATE brain.tasks SET testing_mode = 'OFF' WHERE id = ?", task);
		submit(f, task).andExpect(jsonPath("$.status").value("IN_REVIEW"));
	}

	@Test
	void theProjectSettingTurnsTestingOffForCode() throws Exception {
		Fixture f = fixture();
		patchProject(f, "{\"testingRequiredForCode\":false,\"version\":0}").andExpect(status().isOk())
			.andExpect(jsonPath("$.testingRequiredForCode").value(false));
		assertThat(countRows("SELECT count(*) FROM brain.audit_events WHERE entity_id = ? "
				+ "AND action = 'PROJECT_TESTING_SETTING_CHANGED'", f.project)).isEqualTo(1);

		UUID task = seedTask(f, "IN_PROGRESS", "CODE_CHANGE", "TASK", null);
		submit(f, task).andExpect(jsonPath("$.status").value("IN_REVIEW"));
	}

	@Test
	void membersCannotChangeTheProjectSetting() throws Exception {
		Fixture f = fixture();
		mvc.perform(patch(ORGS + "/" + f.org + "/projects/" + f.project).with(as(f.author))
			.contentType(MediaType.APPLICATION_JSON)
			.content("{\"testingRequiredForCode\":false,\"version\":0}"))
			.andExpect(status().isForbidden());
	}

	@Test
	void defectsAlwaysGoToTesting() throws Exception {
		Fixture f = fixture();
		patchProject(f, "{\"testingRequiredForCode\":false,\"version\":0}").andExpect(status().isOk());
		UUID defect = seedTask(f, "IN_PROGRESS", "PLAN", "DEFECT", "HIGH");
		patchTask(f, defect, "{\"testingMode\":\"OFF\",\"version\":0}").andExpect(status().isUnprocessableContent())
			.andExpect(jsonPath("$.detail").value("Defects always need testing."));
		submit(f, defect).andExpect(jsonPath("$.status").value("IN_TESTING"));
	}

	@Test
	void switchingTestingOffLeavesATaskInTestingWhereItIs() throws Exception {
		Fixture f = fixture();
		UUID task = seedTask(f, "IN_PROGRESS", "CODE_CHANGE", "TASK", null);
		submit(f, task).andExpect(jsonPath("$.status").value("IN_TESTING"));
		patchProject(f, "{\"testingRequiredForCode\":false,\"version\":0}").andExpect(status().isOk());
		assertThat(taskStatus(task)).isEqualTo("IN_TESTING");
		assertThat(countRows("SELECT count(*) FROM brain.test_rounds WHERE task_id = ? AND status = 'OPEN'", task))
			.isEqualTo(1);
	}

	@Test
	void approvalNeedsAPassedRound() throws Exception {
		Fixture f = fixture();
		UUID task = seedTask(f, "IN_PROGRESS", "CODE_CHANGE", "TASK", null);
		submit(f, task).andExpect(jsonPath("$.status").value("IN_TESTING"));
		execute("UPDATE brain.tasks SET status = 'IN_REVIEW' WHERE id = ?", task);
		execute("UPDATE brain.test_rounds SET status = 'FAILED' WHERE task_id = ?", task);

		review(f, task, "approve", "{\"version\":%d}").andExpect(status().isConflict())
			.andExpect(jsonPath("$.detail").value("This work has not passed testing at this commit."));

		execute("UPDATE brain.test_rounds SET status = 'PASSED' WHERE task_id = ?", task);
		review(f, task, "approve", "{\"version\":%d}").andExpect(status().isOk())
			.andExpect(jsonPath("$.status").value("DONE"));
	}

	@Test
	void workReviewedBeforeTestingExistedCanStillBeApproved() throws Exception {
		Fixture f = fixture();
		UUID task = seedTask(f, "IN_REVIEW", "CODE_CHANGE", "TASK", null);
		execute("INSERT INTO brain.task_reviews (id, organization_id, project_id, task_id, task_version, action, "
				+ "actor_id, job_role_id) VALUES (?, ?, ?, ?, 0, 'SUBMITTED', ?, ?)", UUID.randomUUID(), f.org, f.project,
				task, f.author, f.role);
		review(f, task, "approve", "{\"version\":%d}").andExpect(status().isOk());
	}

	@Test
	void approvalMustBeAtTheTestedCommit() throws Exception {
		Fixture f = fixture();
		UUID task = seedTask(f, "IN_PROGRESS", "CODE_CHANGE", "TASK", null);
		seedPullRequest(f, task, HEAD);
		submit(f, task).andExpect(jsonPath("$.status").value("IN_TESTING"));
		execute("UPDATE brain.tasks SET status = 'IN_REVIEW' WHERE id = ?", task);
		execute("UPDATE brain.test_rounds SET status = 'PASSED', tested_sha = 'old1234' WHERE task_id = ?", task);

		review(f, task, "approve", "{\"version\":%d,\"headSha\":\"" + HEAD + "\"}").andExpect(status().isConflict())
			.andExpect(jsonPath("$.detail").value("This work has not passed testing at this commit."));

		execute("UPDATE brain.test_rounds SET tested_sha = ? WHERE task_id = ?", HEAD, task);
		review(f, task, "approve", "{\"version\":%d,\"headSha\":\"" + HEAD + "\"}").andExpect(status().isOk())
			.andExpect(jsonPath("$.status").value("APPROVED"));
	}

	@Test
	void withdrawingFromTestingCancelsTheRound() throws Exception {
		Fixture f = fixture();
		UUID task = seedTask(f, "IN_PROGRESS", "CODE_CHANGE", "TASK", null);
		submit(f, task);
		review(f, task, "withdraw", "{\"version\":%d}").andExpect(status().isOk())
			.andExpect(jsonPath("$.status").value("IN_PROGRESS"));
		assertThat(countRows("SELECT count(*) FROM brain.test_rounds WHERE task_id = ? AND status = 'CANCELLED'", task))
			.isEqualTo(1);
	}

	@Test
	void aNewRoundCopiesTheCasesAsPending() throws Exception {
		Fixture f = fixture();
		UUID task = seedTask(f, "IN_PROGRESS", "CODE_CHANGE", "TASK", null);
		submit(f, task);
		execute("INSERT INTO brain.test_cases (id, organization_id, round_id, position, title, result, result_note, "
				+ "source) SELECT ?, organization_id, id, 0, 'Log in', 'FAIL', 'Broken', 'PERSON' FROM brain.test_rounds "
				+ "WHERE task_id = ?", UUID.randomUUID(), task);
		execute("UPDATE brain.test_rounds SET status = 'FAILED' WHERE task_id = ?", task);
		execute("UPDATE brain.tasks SET status = 'IN_PROGRESS' WHERE id = ?", task);

		submit(f, task).andExpect(jsonPath("$.status").value("IN_TESTING"));

		assertThat(countRows("SELECT count(*) FROM brain.test_cases c JOIN brain.test_rounds r ON r.id = c.round_id "
				+ "WHERE r.task_id = ? AND r.round_number = 2 AND c.title = 'Log in' AND c.result = 'PENDING' "
				+ "AND c.result_note IS NULL", task)).isEqualTo(1);
	}

	@Test
	void aRoundLeftOpenByAMergeDoesNotBlockTheNextSubmission() throws Exception {
		Fixture f = fixture();
		UUID task = seedTask(f, "IN_PROGRESS", "CODE_CHANGE", "TASK", null);
		submit(f, task).andExpect(jsonPath("$.status").value("IN_TESTING"));
		// Merged on GitHub while in testing, then reopened.
		execute("UPDATE brain.tasks SET status = 'IN_PROGRESS' WHERE id = ?", task);

		submit(f, task).andExpect(status().isOk()).andExpect(jsonPath("$.status").value("IN_TESTING"));

		assertThat(countRows("SELECT count(*) FROM brain.test_rounds WHERE task_id = ? AND status = 'OPEN' "
				+ "AND round_number = 2", task)).isEqualTo(1);
		assertThat(countRows("SELECT count(*) FROM brain.test_rounds WHERE task_id = ? AND status = 'CANCELLED'", task))
			.isEqualTo(1);
	}

	@Test
	void aDefectWithoutAJobRoleCannotBeMarkedDoneUntested() throws Exception {
		Fixture f = fixture();
		UUID defect = UUID.randomUUID();
		execute("INSERT INTO brain.tasks (id, organization_id, project_id, title, status, created_by, task_type, severity) "
				+ "VALUES (?, ?, ?, 'Imported bug', 'BACKLOG', ?, 'DEFECT', 'HIGH')", defect, f.org, f.project, f.owner);

		patchTask(f, defect, "{\"status\":\"DONE\",\"version\":0}").andExpect(status().isConflict())
			.andExpect(jsonPath("$.detail").value("This work has not passed testing. Set a job role and submit it."));
		patchTask(f, defect, "{\"status\":\"TODO\",\"version\":0}").andExpect(status().isOk());
	}

	@Test
	void aPlainStatusEditCannotLeaveTesting() throws Exception {
		Fixture f = fixture();
		UUID task = seedTask(f, "IN_PROGRESS", "CODE_CHANGE", "TASK", null);
		submit(f, task);
		patchTask(f, task, "{\"status\":\"TODO\",\"version\":%d}".formatted(version(task)))
			.andExpect(status().isConflict());
		patchTask(f, task, "{\"responsibleJobRoleId\":\"" + seedJobRole(f.org, "Frontend", true) + "\",\"version\":"
				+ version(task) + "}")
			.andExpect(status().isConflict());
	}

	@Test
	void testingModeChangesOnlyBeforeSubmission() throws Exception {
		Fixture f = fixture();
		UUID task = seedTask(f, "TODO", "PLAN", "TASK", null);
		patchTask(f, task, "{\"testingMode\":\"ON\",\"version\":0}").andExpect(status().isOk())
			.andExpect(jsonPath("$.testingMode").value("ON"));
		assertThat(countRows("SELECT count(*) FROM brain.audit_events WHERE entity_id = ? "
				+ "AND action = 'TASK_TESTING_MODE_CHANGED'", task)).isEqualTo(1);

		execute("UPDATE brain.tasks SET status = 'IN_TESTING' WHERE id = ?", task);
		patchTask(f, task, "{\"testingMode\":\"OFF\",\"version\":%d}".formatted(version(task)))
			.andExpect(status().isConflict())
			.andExpect(jsonPath("$.detail").value("Change testing before the task is submitted."));
	}

	private ResultActions submit(Fixture f, UUID task) throws Exception {
		return review(f, task, "submit", "{\"version\":%d}");
	}

	private ResultActions review(Fixture f, UUID task, String action, String body) throws Exception {
		UUID user = "submit".equals(action) || "withdraw".equals(action) ? f.author : f.owner;
		return mvc.perform(post(ORGS + "/" + f.org + "/tasks/" + task + "/" + action).with(as(user))
			.contentType(MediaType.APPLICATION_JSON)
			.content(body.formatted(version(task))));
	}

	private ResultActions patchTask(Fixture f, UUID task, String body) throws Exception {
		return mvc.perform(patch(ORGS + "/" + f.org + "/tasks/" + task).with(as(f.owner))
			.contentType(MediaType.APPLICATION_JSON)
			.content(body));
	}

	private ResultActions patchProject(Fixture f, String body) throws Exception {
		return mvc.perform(patch(ORGS + "/" + f.org + "/projects/" + f.project).with(as(f.owner))
			.contentType(MediaType.APPLICATION_JSON)
			.content(body));
	}

	private static long version(UUID task) throws Exception {
		return countRows("SELECT version FROM brain.tasks WHERE id = ?", task);
	}

	private static String taskStatus(UUID task) throws Exception {
		try (var admin = adminConnection();
				var statement = admin.prepareStatement("SELECT status FROM brain.tasks WHERE id = ?")) {
			statement.setObject(1, task);
			try (var rows = statement.executeQuery()) {
				rows.next();
				return rows.getString(1);
			}
		}
	}

	private record Fixture(UUID owner, UUID author, UUID org, UUID project, UUID role) {
	}

	private static Fixture fixture() throws Exception {
		UUID owner = seedProfile();
		UUID org = seedOrg(owner);
		UUID author = seedMember(org, "MEMBER");
		UUID role = seedJobRole(org, "Backend", true);
		UUID project = seedProject(org, owner, "ACTIVE");
		return new Fixture(owner, author, org, project, role);
	}

	private static UUID seedTask(Fixture f, String status, String outputKind, String type, String severity)
			throws Exception {
		UUID task = UUID.randomUUID();
		execute("INSERT INTO brain.tasks (id, organization_id, project_id, title, status, created_by, "
				+ "responsible_job_role_id, task_type, severity) VALUES (?, ?, ?, 'Add login', ?, ?, ?, ?, ?)", task,
				f.org, f.project, status, f.owner, f.role, type, severity);
		execute("INSERT INTO brain.task_contracts (id, organization_id, project_id, task_id, version, goal, "
				+ "acceptance_criteria, output_kind, checks, created_by) VALUES (?, ?, ?, ?, 1, 'Add login', "
				+ "'[\"Works\"]'::jsonb, ?, ARRAY[]::text[], ?)", UUID.randomUUID(), f.org, f.project, task, outputKind,
				f.owner);
		return task;
	}

	private static void seedPullRequest(Fixture f, UUID task, String head) throws Exception {
		UUID repo = UUID.randomUUID();
		execute("INSERT INTO brain.project_repositories (id, organization_id, project_id, github_owner, github_repo, "
				+ "github_repo_id, installation_id, default_branch, linked_by) VALUES (?, ?, ?, 'acme', 'shop', 42, 7, "
				+ "'main', ?)", repo, f.org, f.project, f.owner);
		execute("INSERT INTO brain.task_pull_requests (id, organization_id, project_id, task_id, repository_id, branch, "
				+ "number, url, state, head_sha) VALUES (?, ?, ?, ?, ?, 'pb/abc-login', 5, "
				+ "'https://github.com/acme/shop/pull/5', 'OPEN', ?)", UUID.randomUUID(), f.org, f.project, task, repo,
				head);
	}

	private static String pull(String head) {
		return "{\"number\":5,\"html_url\":\"https://github.com/acme/shop/pull/5\",\"state\":\"open\",\"merged\":false,"
				+ "\"draft\":false,\"head\":{\"sha\":\"" + head + "\"},\"merge_commit_sha\":null,\"node_id\":\"PR_node5\"}";
	}

}
