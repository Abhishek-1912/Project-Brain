package com.projectbrain;

import static com.projectbrain.support.GitHubTestSupport.GITHUB;
import static org.assertj.core.api.Assertions.assertThat;
import static org.hamcrest.Matchers.hasSize;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.delete;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.get;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.patch;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.post;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.put;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.jsonPath;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.status;

import java.util.UUID;

import com.jayway.jsonpath.JsonPath;
import com.projectbrain.organization.api.OrgTx;
import com.projectbrain.support.GitHubTestSupport;
import com.projectbrain.support.TeamApiTestBase;
import com.projectbrain.task.api.TaskRunAccess;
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

@SpringBootTest
@AutoConfigureMockMvc
@TestPropertySource(properties = { "SUPABASE_URL=http://127.0.0.1:1", "APP_CORS_ALLOWED_ORIGINS=http://localhost:5173",
		"projectbrain.worker.watchdog-enabled=false" })
class TestRoundApiTest extends TeamApiTestBase {

	private static final String REPO = "/repos/acme/shop";

	private static final String HEAD = "abc1234";

	@Autowired
	private MockMvc mvc;

	@Autowired
	private TaskRunAccess runAccess;

	@Autowired
	private OrgTx orgTx;

	@DynamicPropertySource
	static void github(DynamicPropertyRegistry registry) {
		GitHubTestSupport.register(registry);
	}

	@BeforeEach
	void reset() {
		GITHUB.clear();
		GitHubTestSupport.privateRepository("acme", "shop", 42);
		GITHUB.on("GET", REPO + "/pulls/5", 200, pull(HEAD))
			.on("POST", "/graphql", 200, "{\"data\":{}}")
			.on("POST", REPO + "/issues/5/comments", 201, "{}");
	}

	@Test
	void editorsManageCasesInTheOpenRound() throws Exception {
		Fixture f = fixture(false);
		String first = caseId(addCase(f, f.author, "{\"title\":\"Log in\",\"steps\":\"Open\",\"expectedResult\":\"Home\"}")
			.andExpect(status().isOk())
			.andExpect(jsonPath("$.cases", hasSize(1)))
			.andExpect(jsonPath("$.cases[0].source").value("PERSON"))
			.andExpect(jsonPath("$.cases[0].result").value("PENDING")), 0);
		addCase(f, f.author, "{\"title\":\"Log out\"}").andExpect(jsonPath("$.cases[1].title").value("Log out"));

		mvc.perform(patch(cases(f) + "/" + first).with(as(f.author))
			.contentType(MediaType.APPLICATION_JSON)
			.content("{\"position\":1,\"title\":\"Log in again\"}"))
			.andExpect(status().isOk())
			.andExpect(jsonPath("$.cases[0].title").value("Log out"))
			.andExpect(jsonPath("$.cases[1].title").value("Log in again"));
		mvc.perform(delete(cases(f) + "/" + first).with(as(f.author)))
			.andExpect(status().isOk())
			.andExpect(jsonPath("$.cases", hasSize(1)));

		mvc.perform(get(ORGS + "/" + f.org + "/tasks/" + f.task + "/test-rounds").with(as(f.author)))
			.andExpect(status().isOk())
			.andExpect(jsonPath("$.rounds", hasSize(1)))
			.andExpect(jsonPath("$.rounds[0].number").value(1))
			.andExpect(jsonPath("$.canSignOff").value(false));
	}

	@Test
	void aRoundHoldsAtMostFiftyCases() throws Exception {
		Fixture f = fixture(false);
		for (int i = 0; i < 50; i++) {
			seedCase(f, i, "Case " + i, "PENDING");
		}
		addCase(f, f.author, "{\"title\":\"One too many\"}").andExpect(status().isUnprocessableContent())
			.andExpect(jsonPath("$.detail").value("A testing round holds at most 50 test cases."));
	}

	@Test
	void onlyQaApproversRecordResultsAndSignOff() throws Exception {
		Fixture f = fixture(false);
		UUID item = seedCase(f, 0, "Log in", "PENDING");
		result(f, f.author, item, "{\"result\":\"PASS\"}").andExpect(status().isForbidden());
		signOff(f, f.author, "{\"outcome\":\"PASSED\",\"version\":%d}").andExpect(status().isForbidden());

		result(f, f.tester, item, "{\"result\":\"PASS\",\"note\":\"Fine\"}").andExpect(status().isOk())
			.andExpect(jsonPath("$.cases[0].result").value("PASS"))
			.andExpect(jsonPath("$.cases[0].resultNote").value("Fine"));
		mvc.perform(get(ORGS + "/" + f.org + "/tasks/" + f.task + "/test-rounds").with(as(f.tester)))
			.andExpect(jsonPath("$.canSignOff").value(true));
	}

	@Test
	void theOwnerSignsOffWhenNobodyHoldsTheQaRole() throws Exception {
		Fixture f = fixture(false);
		execute("DELETE FROM brain.project_job_roles WHERE user_id = ?", f.tester);
		UUID item = seedCase(f, 0, "Log in", "PENDING");
		result(f, f.owner, item, "{\"result\":\"PASS\"}").andExpect(status().isOk());
	}

	@Test
	void theSubmitterCannotTestTheirOwnWorkUnlessAllowed() throws Exception {
		Fixture f = fixture(false);
		assignJobRole(f.org, f.project, f.author, f.qaRole, f.owner);
		execute("DELETE FROM brain.project_job_roles WHERE user_id = ?", f.tester);
		execute("UPDATE brain.organizations SET allow_self_approval = false WHERE id = ?", f.org);
		UUID item = seedCase(f, 0, "Log in", "PENDING");
		result(f, f.author, item, "{\"result\":\"PASS\"}").andExpect(status().isForbidden());

		execute("UPDATE brain.organizations SET allow_self_approval = true WHERE id = ?", f.org);
		result(f, f.author, item, "{\"result\":\"PASS\"}").andExpect(status().isOk());
	}

	@Test
	void passingNeedsEveryCaseMarked() throws Exception {
		Fixture f = fixture(false);
		seedCase(f, 0, "Log in", "PASS");
		seedCase(f, 1, "Log out", "PENDING");
		signOff(f, f.tester, "{\"outcome\":\"PASSED\",\"version\":%d}").andExpect(status().isUnprocessableContent())
			.andExpect(jsonPath("$.detail").value("Mark every test case before passing."));
	}

	@Test
	void failingAutomatedTestsNeedANoteToPass() throws Exception {
		Fixture f = fixture(false);
		seedCase(f, 0, "Log in", "PASS");
		execute("UPDATE brain.test_rounds SET tests_failed = 2 WHERE id = ?", f.round);
		signOff(f, f.tester, "{\"outcome\":\"PASSED\",\"version\":%d}").andExpect(status().isUnprocessableContent())
			.andExpect(jsonPath("$.detail").value("Failing automated tests need a note."));
		signOff(f, f.tester, "{\"outcome\":\"PASSED\",\"note\":\"Known flaky test\",\"version\":%d}")
			.andExpect(status().isOk());
	}

	@Test
	void passingMovesTheTaskToReview() throws Exception {
		Fixture f = fixture(false);
		seedCase(f, 0, "Log in", "PASS");
		seedCase(f, 1, "Edge case", "SKIP");
		signOff(f, f.tester, "{\"outcome\":\"PASSED\",\"version\":%d}").andExpect(status().isOk())
			.andExpect(jsonPath("$.status").value("PASSED"))
			.andExpect(jsonPath("$.signedOffBy").value(f.tester.toString()));

		assertThat(countRows("SELECT count(*) FROM brain.tasks WHERE id = ? AND status = 'IN_REVIEW'", f.task))
			.isEqualTo(1);
		assertThat(countRows("SELECT count(*) FROM brain.task_reviews WHERE task_id = ? AND action = 'TESTING_PASSED' "
				+ "AND actor_id = ?", f.task, f.tester)).isEqualTo(1);
		assertThat(countRows("SELECT count(*) FROM brain.audit_events WHERE entity_id = ? AND action = 'TEST_ROUND_PASSED'",
				f.round)).isEqualTo(1);
	}

	@Test
	void failingSendsTheTaskBackWithTheFailedCases() throws Exception {
		Fixture f = fixture(false);
		seedCase(f, 0, "Log in", "PASS");
		UUID broken = seedCase(f, 1, "Wrong password", "PENDING");
		result(f, f.tester, broken, "{\"result\":\"FAIL\",\"note\":\"No error shown\"}").andExpect(status().isOk());
		signOff(f, f.tester, "{\"outcome\":\"FAILED\",\"note\":\"Please fix\",\"version\":%d}").andExpect(status().isOk())
			.andExpect(jsonPath("$.status").value("FAILED"));

		assertThat(countRows("SELECT count(*) FROM brain.tasks WHERE id = ? AND status = 'IN_PROGRESS'", f.task))
			.isEqualTo(1);
		assertThat(orgTx.withOrgContext(f.owner, f.org, () -> runAccess.rejectionComments(f.org, f.task))).singleElement()
			.asString()
			.contains("Wrong password")
			.contains("No error shown")
			.contains("Please fix");
	}

	@Test
	void failingNeedsAFailedCaseOrANote() throws Exception {
		Fixture f = fixture(false);
		seedCase(f, 0, "Log in", "PASS");
		signOff(f, f.tester, "{\"outcome\":\"FAILED\",\"version\":%d}").andExpect(status().isUnprocessableContent())
			.andExpect(jsonPath("$.detail").value("Failing testing needs a failed test case or a note."));
	}

	@Test
	void failingCodePostsOnThePullRequest() throws Exception {
		Fixture f = fixture(true);
		seedCase(f, 0, "Log in", "FAIL");
		signOff(f, f.tester, "{\"outcome\":\"FAILED\",\"headSha\":\"" + HEAD + "\",\"version\":%d}")
			.andExpect(status().isOk());
		assertThat(GITHUB.requests("POST", REPO + "/issues/5/comments")).hasSize(1);
		assertThat(GITHUB.requests("POST", "/graphql").get(0).body()).contains("convertPullRequestToDraft");
	}

	@Test
	void signingOffCodeNeedsTheCurrentHead() throws Exception {
		Fixture f = fixture(true);
		seedCase(f, 0, "Log in", "PASS");
		signOff(f, f.tester, "{\"outcome\":\"PASSED\",\"version\":%d}").andExpect(status().isUnprocessableContent())
			.andExpect(jsonPath("$.detail").value("Signing off code needs the commit you tested."));

		GITHUB.on("GET", REPO + "/pulls/5", 200, pull("def5678"));
		signOff(f, f.tester, "{\"outcome\":\"PASSED\",\"headSha\":\"" + HEAD + "\",\"version\":%d}")
			.andExpect(status().isConflict())
			.andExpect(jsonPath("$.detail").value("The pull request changed. Look at the new commits and test again."));
		assertThat(countRows("SELECT count(*) FROM brain.tasks WHERE id = ? AND status = 'IN_TESTING'", f.task))
			.isEqualTo(1);

		signOff(f, f.tester, "{\"outcome\":\"PASSED\",\"headSha\":\"def5678\",\"version\":%d}").andExpect(status().isOk())
			.andExpect(jsonPath("$.testedSha").value("def5678"));
	}

	@Test
	void anOldRoundVersionIsRefused() throws Exception {
		Fixture f = fixture(false);
		seedCase(f, 0, "Log in", "PASS");
		mvc.perform(post(ORGS + "/" + f.org + "/tasks/" + f.task + "/test-rounds/current/sign-off").with(as(f.tester))
			.contentType(MediaType.APPLICATION_JSON)
			.content("{\"outcome\":\"PASSED\",\"version\":99}"))
			.andExpect(status().isConflict());
	}

	@Test
	void signOffNeedsAQaJobRole() throws Exception {
		Fixture f = fixture(false);
		execute("UPDATE brain.job_roles SET active = false WHERE id = ?", f.qaRole);
		UUID item = seedCase(f, 0, "Log in", "PENDING");
		result(f, f.owner, item, "{\"result\":\"PASS\"}").andExpect(status().isConflict())
			.andExpect(jsonPath("$.detail").value("Add a QA job role to the organization first."));
	}

	@Test
	void anotherOrganizationSeesNothing() throws Exception {
		Fixture f = fixture(false);
		Fixture other = fixture(false);
		mvc.perform(get(ORGS + "/" + other.org + "/tasks/" + f.task + "/test-rounds").with(as(other.owner)))
			.andExpect(status().isNotFound());
		addCase(f, other.owner, "{\"title\":\"x\"}").andExpect(status().isNotFound());
	}

	@Test
	void casesChangeOnlyWhileTheTaskIsInTesting() throws Exception {
		Fixture f = fixture(false);
		execute("UPDATE brain.tasks SET status = 'IN_PROGRESS' WHERE id = ?", f.task);
		addCase(f, f.author, "{\"title\":\"Late\"}").andExpect(status().isConflict())
			.andExpect(jsonPath("$.detail").value("The task is not in testing."));
	}

	private ResultActions addCase(Fixture f, UUID user, String body) throws Exception {
		return mvc.perform(post(cases(f)).with(as(user)).contentType(MediaType.APPLICATION_JSON).content(body));
	}

	private ResultActions result(Fixture f, UUID user, UUID item, String body) throws Exception {
		return mvc.perform(put(cases(f) + "/" + item + "/result").with(as(user))
			.contentType(MediaType.APPLICATION_JSON)
			.content(body));
	}

	private ResultActions signOff(Fixture f, UUID user, String body) throws Exception {
		long version = countRows("SELECT version FROM brain.test_rounds WHERE id = ?", f.round);
		return mvc.perform(post(ORGS + "/" + f.org + "/tasks/" + f.task + "/test-rounds/current/sign-off").with(as(user))
			.contentType(MediaType.APPLICATION_JSON)
			.content(body.formatted(version)));
	}

	private static String cases(Fixture f) {
		return ORGS + "/" + f.org + "/tasks/" + f.task + "/test-rounds/current/cases";
	}

	private static String caseId(ResultActions actions, int index) throws Exception {
		return JsonPath.read(actions.andReturn().getResponse().getContentAsString(), "$.cases[" + index + "].id");
	}

	private record Fixture(UUID owner, UUID author, UUID tester, UUID org, UUID project, UUID task, UUID round,
			UUID qaRole) {
	}

	/** A task in testing with an open round, submitted by the author. The tester holds QA on the project. */
	private static Fixture fixture(boolean withPullRequest) throws Exception {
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
		if (withPullRequest) {
			UUID repo = UUID.randomUUID();
			execute("INSERT INTO brain.project_repositories (id, organization_id, project_id, github_owner, github_repo, "
					+ "github_repo_id, installation_id, default_branch, linked_by) VALUES (?, ?, ?, 'acme', 'shop', 42, 7, "
					+ "'main', ?)", repo, org, project, owner);
			execute("INSERT INTO brain.task_pull_requests (id, organization_id, project_id, task_id, repository_id, "
					+ "branch, number, url, state, head_sha) VALUES (?, ?, ?, ?, ?, 'pb/abc-login', 5, "
					+ "'https://github.com/acme/shop/pull/5', 'OPEN', ?)", UUID.randomUUID(), org, project, task, repo,
					HEAD);
		}
		UUID round = UUID.randomUUID();
		execute("INSERT INTO brain.test_rounds (id, organization_id, project_id, task_id, round_number, status, "
				+ "tested_sha, start_sha) VALUES (?, ?, ?, ?, 1, 'OPEN', ?, ?)", round, org, project, task,
				withPullRequest ? HEAD : null, withPullRequest ? HEAD : null);
		return new Fixture(owner, author, tester, org, project, task, round, qaRole);
	}

	private static UUID seedCase(Fixture f, int position, String title, String result) throws Exception {
		UUID id = UUID.randomUUID();
		execute("INSERT INTO brain.test_cases (id, organization_id, round_id, position, title, result, source) "
				+ "VALUES (?, ?, ?, ?, ?, ?, 'AGENT')", id, f.org, f.round, position, title, result);
		return id;
	}

	private static String pull(String head) {
		return "{\"number\":5,\"html_url\":\"https://github.com/acme/shop/pull/5\",\"state\":\"open\",\"merged\":false,"
				+ "\"draft\":false,\"head\":{\"sha\":\"" + head + "\"},\"merge_commit_sha\":null,\"node_id\":\"PR_node5\"}";
	}

}
