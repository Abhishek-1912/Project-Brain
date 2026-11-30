package com.projectbrain.delivery;

import static com.projectbrain.support.GitHubTestSupport.GITHUB;
import static org.assertj.core.api.Assertions.assertThat;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.patch;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.post;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.jsonPath;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.status;

import java.util.UUID;

import com.projectbrain.delivery.api.PullRequestReviews;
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
import tools.jackson.databind.JsonNode;
import tools.jackson.databind.json.JsonMapper;

@SpringBootTest
@AutoConfigureMockMvc
@TestPropertySource(properties = { "SUPABASE_URL=http://127.0.0.1:1", "APP_CORS_ALLOWED_ORIGINS=http://localhost:5173",
		"projectbrain.worker.watchdog-enabled=false" })
class CodingReviewApiTest extends TeamApiTestBase {

	private static final String REPO = "/repos/acme/shop";

	private static final String HEAD = "abc1234";

	private final JsonMapper json = JsonMapper.builder().build();

	@Autowired
	private MockMvc mvc;

	@Autowired
	private PullRequestReviews pullRequestReviews;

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
			.on("POST", REPO + "/statuses/" + HEAD, 201, "{}")
			.on("POST", REPO + "/issues/5/comments", 201, "{}");
	}

	@Test
	void approvingTheCurrentHeadWaitsForTheMerge() throws Exception {
		Fixture f = codingTaskInReview();

		review(f, "approve", "{\"version\":%d,\"headSha\":\"" + HEAD + "\"}").andExpect(status().isOk())
			.andExpect(jsonPath("$.status").value("APPROVED"));

		assertThat(text("SELECT status FROM brain.tasks WHERE id = ?", f.task)).isEqualTo("APPROVED");
		assertThat(text("SELECT approved_sha FROM brain.task_pull_requests WHERE task_id = ?", f.task)).isEqualTo(HEAD);
		assertThat(countRows("SELECT count(*) FROM brain.task_reviews WHERE task_id = ? AND action = 'APPROVED' "
				+ "AND approved_sha = ?", f.task, HEAD)).isEqualTo(1);
		JsonNode status = json.readTree(GITHUB.requests("POST", REPO + "/statuses/" + HEAD).get(0).body());
		assertThat(status.get("state").asString()).isEqualTo("success");
		assertThat(status.get("context").asString()).isEqualTo("project-brain/approval");
		assertThat(status.get("description").asString()).isEqualTo("Approved in Project Brain");
	}

	@Test
	void anOldHeadIsRefused() throws Exception {
		Fixture f = codingTaskInReview();
		GITHUB.on("GET", REPO + "/pulls/5", 200, pull("def5678"));

		review(f, "approve", "{\"version\":%d,\"headSha\":\"" + HEAD + "\"}").andExpect(status().isConflict())
			.andExpect(jsonPath("$.detail").value("The pull request changed. Look at the new commits and approve again."));

		assertThat(text("SELECT status FROM brain.tasks WHERE id = ?", f.task)).isEqualTo("IN_REVIEW");
		assertThat(GITHUB.requests("POST", REPO + "/statuses/" + HEAD)).isEmpty();
	}

	@Test
	void approvingCodeNeedsTheReviewedCommit() throws Exception {
		Fixture f = codingTaskInReview();

		review(f, "approve", "{\"version\":%d}").andExpect(status().isUnprocessableEntity())
			.andExpect(jsonPath("$.detail").value("Approving a pull request needs the commit you reviewed."));
	}

	@Test
	void aRejectionIsPostedOnThePullRequestWhichGoesBackToDraft() throws Exception {
		Fixture f = codingTaskInReview();

		review(f, "reject", "{\"version\":%d,\"comment\":\"Please add a test for a wrong password.\"}")
			.andExpect(status().isOk())
			.andExpect(jsonPath("$.status").value("IN_PROGRESS"))
			.andExpect(jsonPath("$.githubWarning").doesNotExist());

		JsonNode comment = json.readTree(GITHUB.requests("POST", REPO + "/issues/5/comments").get(0).body());
		assertThat(comment.get("body").asString()).startsWith("Changes requested in Project Brain by Reviewer Ray:")
			.endsWith("Please add a test for a wrong password.");
		assertThat(GITHUB.requests("POST", "/graphql").get(0).body()).contains("convertPullRequestToDraft");
	}

	@Test
	void aGitHubFailureDoesNotUndoTheRejection() throws Exception {
		Fixture f = codingTaskInReview();
		GITHUB.on("POST", REPO + "/issues/5/comments", 502, "{}");

		review(f, "reject", "{\"version\":%d,\"comment\":\"Fix it.\"}").andExpect(status().isOk())
			.andExpect(jsonPath("$.status").value("IN_PROGRESS"))
			.andExpect(jsonPath("$.githubWarning")
				.value("Rejected, but the comment could not be posted on GitHub. Add it there by hand."));
	}

	@Test
	void approvedCannotBeSetByHand() throws Exception {
		Fixture f = codingTaskInReview();
		execute("UPDATE brain.tasks SET status = 'IN_PROGRESS' WHERE id = ?", f.task);

		mvc.perform(patch(ORGS + "/" + f.org + "/tasks/" + f.task).with(as(f.owner))
			.contentType(MediaType.APPLICATION_JSON)
			.content("{\"version\":" + version(f.task) + ",\"status\":\"APPROVED\"}"))
			.andExpect(status().isConflict());
	}

	@Test
	void newCommitsAfterApprovalSendTheTaskBackToReview() throws Exception {
		Fixture f = codingTaskInReview();
		review(f, "approve", "{\"version\":%d,\"headSha\":\"" + HEAD + "\"}").andExpect(status().isOk());
		GITHUB.on("POST", REPO + "/statuses/" + HEAD, 201, "{}");
		GITHUB.clear();

		pullRequestReviews.markStale(f.org, f.task);

		assertThat(text("SELECT status FROM brain.tasks WHERE id = ?", f.task)).isEqualTo("IN_REVIEW");
		assertThat(text("SELECT coalesce(approved_sha, 'none') FROM brain.task_pull_requests WHERE task_id = ?", f.task))
			.isEqualTo("none");
		assertThat(countRows("SELECT count(*) FROM brain.task_reviews WHERE task_id = ? AND action = 'STALE'", f.task))
			.isEqualTo(1);
		assertThat(countRows("SELECT count(*) FROM brain.audit_events WHERE organization_id = ? "
				+ "AND action = 'TASK_APPROVAL_STALE'", f.org)).isEqualTo(1);
		JsonNode status = json.readTree(GITHUB.requests("POST", REPO + "/statuses/" + HEAD).get(0).body());
		assertThat(status.get("state").asString()).isEqualTo("pending");
	}

	@Test
	void aTaskWithoutAPullRequestIsApprovedToDoneAsBefore() throws Exception {
		Fixture f = codingTaskInReview();
		execute("DELETE FROM brain.task_pull_requests WHERE task_id = ?", f.task);

		review(f, "approve", "{\"version\":%d}").andExpect(status().isOk()).andExpect(jsonPath("$.status").value("DONE"));
	}

	private record Fixture(UUID owner, UUID org, UUID project, UUID task) {
	}

	/** A task in review with an open pull request at HEAD, approved by the Owner because nobody holds its role. */
	private static Fixture codingTaskInReview() throws Exception {
		UUID owner = seedProfile();
		execute("UPDATE brain.profiles SET display_name = 'Reviewer Ray' WHERE id = ?", owner);
		UUID org = seedOrg(owner);
		UUID role = seedJobRole(org, "Backend", true);
		UUID project = seedProject(org, owner, "ACTIVE");
		UUID task = UUID.randomUUID();
		execute("INSERT INTO brain.tasks (id, organization_id, project_id, title, status, created_by, "
				+ "responsible_job_role_id) VALUES (?, ?, ?, 'Add login', 'IN_REVIEW', ?, ?)", task, org, project, owner,
				role);
		UUID repo = UUID.randomUUID();
		execute("INSERT INTO brain.project_repositories (id, organization_id, project_id, github_owner, github_repo, "
				+ "github_repo_id, installation_id, default_branch, linked_by) VALUES (?, ?, ?, 'acme', 'shop', 42, 7, "
				+ "'main', ?)", repo, org, project, owner);
		execute("INSERT INTO brain.task_pull_requests (id, organization_id, project_id, task_id, repository_id, branch, "
				+ "number, url, state, head_sha) VALUES (?, ?, ?, ?, ?, 'pb/abc-login', 5, "
				+ "'https://github.com/acme/shop/pull/5', 'OPEN', ?)", UUID.randomUUID(), org, project, task, repo, HEAD);
		execute("INSERT INTO brain.task_reviews (id, organization_id, project_id, task_id, task_version, action, "
				+ "actor_id, job_role_id) VALUES (?, ?, ?, ?, 0, 'SUBMITTED', ?, ?)", UUID.randomUUID(), org, project,
				task, owner, role);
		return new Fixture(owner, org, project, task);
	}

	private ResultActions review(Fixture f, String action, String body) throws Exception {
		return mvc.perform(post(ORGS + "/" + f.org + "/tasks/" + f.task + "/" + action).with(as(f.owner))
			.contentType(MediaType.APPLICATION_JSON)
			.content(body.formatted(version(f.task))));
	}

	private static long version(UUID task) throws Exception {
		return Long.parseLong(text("SELECT version FROM brain.tasks WHERE id = ?", task));
	}

	private static String text(String sql, UUID param) throws Exception {
		try (var admin = adminConnection(); var statement = admin.prepareStatement(sql)) {
			statement.setObject(1, param);
			try (var rows = statement.executeQuery()) {
				rows.next();
				return rows.getString(1);
			}
		}
	}

	private static String pull(String head) {
		return "{\"number\":5,\"html_url\":\"https://github.com/acme/shop/pull/5\",\"state\":\"open\",\"merged\":false,"
				+ "\"draft\":false,\"head\":{\"sha\":\"" + head + "\"},\"merge_commit_sha\":null,\"node_id\":\"PR_node5\"}";
	}

}
