package com.projectbrain.delivery;

import static com.projectbrain.support.GitHubTestSupport.GITHUB;
import static org.assertj.core.api.Assertions.assertThat;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.get;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.post;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.put;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.jsonPath;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.status;

import java.util.List;
import java.util.UUID;
import java.util.concurrent.CopyOnWriteArrayList;
import java.util.function.Consumer;

import com.jayway.jsonpath.JsonPath;
import com.projectbrain.agent.AgentAiClient;
import com.projectbrain.support.GitHubTestSupport;
import com.projectbrain.support.TeamApiTestBase;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.test.context.SpringBootTest;
import org.springframework.boot.test.context.TestConfiguration;
import org.springframework.boot.webmvc.test.autoconfigure.AutoConfigureMockMvc;
import org.springframework.context.annotation.Bean;
import org.springframework.context.annotation.Import;
import org.springframework.context.annotation.Primary;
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
@Import(CodingRunApiTest.Fakes.class)
@TestPropertySource(properties = { "SUPABASE_URL=http://127.0.0.1:1", "APP_CORS_ALLOWED_ORIGINS=http://localhost:5173",
		"AI_PROVIDER=groq", "projectbrain.worker.watchdog-enabled=false",
		"projectbrain.ai.models[0].provider=groq", "projectbrain.ai.models[0].model=strong",
		"projectbrain.ai.models[0].display-name=Strong", "projectbrain.ai.models[0].billing-tier=FREE",
		"projectbrain.ai.models[0].input-usd-per-million=0", "projectbrain.ai.models[0].output-usd-per-million=0",
		"projectbrain.ai.models[0].tier=STRONG",
		"projectbrain.ai.models[1].provider=groq", "projectbrain.ai.models[1].model=cheap",
		"projectbrain.ai.models[1].display-name=Cheap", "projectbrain.ai.models[1].billing-tier=FREE",
		"projectbrain.ai.models[1].input-usd-per-million=0", "projectbrain.ai.models[1].output-usd-per-million=0",
		"projectbrain.ai.models[1].tier=CHEAP" })
class CodingRunApiTest extends TeamApiTestBase {

	private static final String REPO = "/repos/acme/shop";

	private final JsonMapper json = JsonMapper.builder().build();

	@Autowired
	private MockMvc mvc;

	@Autowired
	private FakeRunner runner;

	@Autowired
	private StubAi ai;

	@Autowired
	private WorkerSlots slots;

	@DynamicPropertySource
	static void github(DynamicPropertyRegistry registry) {
		GitHubTestSupport.register(registry);
	}

	@BeforeEach
	void reset() throws Exception {
		GITHUB.clear();
		GitHubTestSupport.privateRepository("acme", "shop", 42);
		GITHUB.on("GET", REPO + "/git/ref/heads/main", 200, "{\"object\":{\"sha\":\"base1\"}}")
			.on("GET", REPO + "/git/commits/base1", 200, "{\"sha\":\"base1\",\"tree\":{\"sha\":\"tree1\"}}")
			.on("POST", REPO + "/git/commits", 201, "{\"sha\":\"start1\"}")
			.on("POST", REPO + "/git/refs", 201, "{}")
			.on("POST", REPO + "/pulls", 201, pull(5, true, "start1"))
			.on("GET", REPO + "/pulls/5", 200, pull(5, true, "a1b2c3d9"))
			.on("POST", "/graphql", 200, "{\"data\":{}}")
			.on("GET", REPO + "/pulls/5/files?per_page=100&page=1", 200,
					"[{\"filename\":\"src/Login.java\",\"status\":\"added\",\"additions\":40,\"deletions\":0}]")
			.on("GET", REPO + "/pulls/5/files?per_page=100&page=2", 200, "[]");
		// Runs from earlier tests in this context keep their slots in memory, so free them.
		try (var admin = adminConnection();
				var rows = admin.prepareStatement("SELECT id FROM brain.ai_runs").executeQuery()) {
			while (rows.next()) {
				slots.release(rows.getObject(1, UUID.class));
			}
		}
		runner.started.clear();
		runner.stopped.clear();
		runner.fail = false;
		ai.requests.clear();
	}

	@Test
	void aRunOpensABranchAndADraftPullRequestThenStartsTheWorker() throws Exception {
		Fixture f = fixture();

		UUID run = start(f, f.task).andExpect(status().isAccepted()).andReturn().runId();

		String branch = branch(f.task);
		JsonNode ref = json.readTree(GITHUB.requests("POST", REPO + "/git/refs").get(0).body());
		assertThat(ref.get("ref").asString()).isEqualTo("refs/heads/" + branch);
		JsonNode commit = json.readTree(GITHUB.requests("POST", REPO + "/git/commits").get(0).body());
		assertThat(commit.get("message").asString()).isEqualTo("Start: Add login page");
		JsonNode pr = json.readTree(GITHUB.requests("POST", REPO + "/pulls").get(0).body());
		assertThat(pr.get("draft").asBoolean()).isTrue();
		assertThat(pr.get("head").asString()).isEqualTo(branch);
		assertThat(pr.get("base").asString()).isEqualTo("main");
		assertThat(pr.get("title").asString()).isEqualTo("Add login page");
		assertThat(pr.get("body").asString()).contains("Let people sign in").contains("- [ ] A user can sign in")
			.contains("?task=" + f.task);
		assertThat(runner.started).hasSize(1);
		assertThat(runner.started.get(0).runId()).isEqualTo(run);
		assertThat(runner.started.get(0).ticket()).startsWith("pbw_");
		assertThat(countRows("SELECT count(*) FROM brain.ai_runs WHERE id = ? AND worker_handle = ?", run,
				"container-" + run)).isEqualTo(1);
		mvc.perform(get(ORGS + "/" + f.org + "/tasks/" + f.task + "/pull-request").with(as(f.viewer)))
			.andExpect(status().isOk())
			.andExpect(jsonPath("$.number").value(5))
			.andExpect(jsonPath("$.url").value("https://github.com/acme/shop/pull/5"))
			.andExpect(jsonPath("$.state").value("OPEN"))
			.andExpect(jsonPath("$.branch").value(branch));
		assertThat(countRows("SELECT count(*) FROM brain.audit_events WHERE organization_id = ? "
				+ "AND action = 'PULL_REQUEST_OPENED'", f.org)).isEqualTo(1);
		assertThat(ai.requests).isEmpty();
	}

	@Test
	void aRerunReusesTheOpenPullRequestAsADraft() throws Exception {
		Fixture f = fixture();
		seedPullRequest(f, branch(f.task), "OPEN");

		start(f, f.task).andExpect(status().isAccepted());

		assertThat(GITHUB.requests("POST", REPO + "/pulls")).isEmpty();
		assertThat(GITHUB.requests("POST", REPO + "/git/refs")).isEmpty();
		assertThat(GITHUB.requests("POST", "/graphql").get(0).body()).contains("convertPullRequestToDraft");
		assertThat(runner.started).hasSize(1);
	}

	@Test
	void afterAClosedPullRequestTheNewBranchGetsASuffix() throws Exception {
		Fixture f = fixture();
		seedPullRequest(f, branch(f.task), "CLOSED");

		start(f, f.task).andExpect(status().isAccepted());

		JsonNode ref = json.readTree(GITHUB.requests("POST", REPO + "/git/refs").get(0).body());
		assertThat(ref.get("ref").asString()).isEqualTo("refs/heads/" + branch(f.task) + "-2");
	}

	@Test
	void aBranchAndPullRequestLeftOnGitHubByAnEarlierAttemptAreReused() throws Exception {
		Fixture f = fixture();
		String branch = branch(f.task);
		GITHUB.on("POST", REPO + "/git/refs", 422, "{\"message\":\"Reference already exists\"}")
			.on("GET", REPO + "/git/ref/heads/" + branch, 200, "{\"object\":{\"sha\":\"start0\"}}")
			.on("POST", REPO + "/pulls", 422, "{\"message\":\"A pull request already exists\"}")
			.on("GET", REPO + "/pulls?head=" + java.net.URLEncoder.encode("acme:" + branch, java.nio.charset.StandardCharsets.UTF_8)
					+ "&state=open", 200, "[" + pull(5, true, "start0") + "]");

		UUID run = start(f, f.task).andExpect(status().isAccepted()).andReturn().runId();

		assertThat(runStatus(run)).isEqualTo("QUEUED null");
		assertThat(runner.started).hasSize(1);
		assertThat(countRows("SELECT count(*) FROM brain.task_pull_requests WHERE task_id = ? AND number = 5 "
				+ "AND state = 'OPEN' AND branch = ?", f.task, branch)).isEqualTo(1);
	}

	@Test
	void anUnreachableRepositoryRefusesTheRunAndLeavesNoRun() throws Exception {
		Fixture f = fixture();
		GITHUB.on("GET", REPO, 404, "{}");

		start(f, f.task).andExpect(status().isConflict())
			.andExpect(jsonPath("$.detail")
				.value("Project Brain cannot reach the linked repository. Re-check it on the project screen."));

		assertThat(countRows("SELECT count(*) FROM brain.ai_runs WHERE task_id = ?", f.task)).isZero();
		assertThat(runner.started).isEmpty();
	}

	@Test
	void onlyOneCodingRunAtATime() throws Exception {
		Fixture f = fixture();
		UUID second = codingTask(f, "Second task");
		start(f, f.task).andExpect(status().isAccepted());

		start(f, second).andExpect(status().isConflict())
			.andExpect(jsonPath("$.detail").value("A coding agent is already running. Try again when it finishes."));

		assertThat(countRows("SELECT count(*) FROM brain.ai_runs WHERE task_id = ?", second)).isZero();
	}

	@Test
	void aWorkerThatCannotStartFailsTheRunAndFreesTheSlot() throws Exception {
		Fixture f = fixture();
		runner.fail = true;

		UUID run = start(f, f.task).andExpect(status().isAccepted()).andReturn().runId();

		assertThat(runStatus(run)).isEqualTo("FAILED WORKER_START_FAILED");
		assertThat(taskStatus(f.task)).isEqualTo("TODO");
		UUID probe = UUID.randomUUID();
		assertThat(slots.tryAcquire(probe)).isTrue();
		slots.release(probe);
	}

	@Test
	void aFinishedRunPutsTheReadyPullRequestInReview() throws Exception {
		Fixture f = fixture();
		execute("UPDATE brain.projects SET testing_required_for_code = false WHERE organization_id = ?", f.org);
		UUID run = start(f, f.task).andReturn().runId();
		String token = claim(run);
		GITHUB.on("GET", REPO + "/git/ref/heads/" + branch(f.task), 200, "{\"object\":{\"sha\":\"a1b2c3d9\"}}");

		finish(run, token, "SUCCEEDED", "a1b2c3d9").andExpect(status().isNoContent());

		assertThat(runStatus(run)).isEqualTo("SUCCEEDED null");
		assertThat(taskStatus(f.task)).isEqualTo("IN_REVIEW");
		assertThat(GITHUB.requests("POST", "/graphql").get(0).body()).contains("markPullRequestReadyForReview");
		assertThat(runner.stopped).contains("container-" + run);
		String body = mvc.perform(get(ORGS + "/" + f.org + "/agent-runs/" + run).with(as(f.owner)))
			.andExpect(status().isOk())
			.andReturn().getResponse().getContentAsString();
		assertThat((String) JsonPath.read(body, "$.submission.outputKind")).isEqualTo("CODE_CHANGE");
		assertThat((String) JsonPath.read(body, "$.submission.content.pullRequest.url"))
			.isEqualTo("https://github.com/acme/shop/pull/5");
		assertThat((String) JsonPath.read(body, "$.submission.content.headSha")).isEqualTo("a1b2c3d9");
		assertThat((String) JsonPath.read(body, "$.submission.content.changedFiles[0].path")).isEqualTo("src/Login.java");
		assertThat((Integer) JsonPath.read(body, "$.submission.content.checks[0].failed")).isEqualTo(1);
		assertThat((Boolean) JsonPath.read(body, "$.submission.criteriaReport[0].met")).isTrue();
		assertThat(countRows("SELECT count(*) FROM brain.task_pull_requests WHERE task_id = ? AND head_sha = 'a1b2c3d9'",
				f.task)).isEqualTo(1);
		UUID probe = UUID.randomUUID();
		assertThat(slots.tryAcquire(probe)).isTrue();
		slots.release(probe);
	}

	@Test
	void aFinishedRunGoesToTestingAtItsHeadWhenTestingIsNeeded() throws Exception {
		Fixture f = fixture();
		UUID run = start(f, f.task).andReturn().runId();
		String token = claim(run);
		GITHUB.on("GET", REPO + "/git/ref/heads/" + branch(f.task), 200, "{\"object\":{\"sha\":\"a1b2c3d9\"}}");

		finish(run, token, "SUCCEEDED", "a1b2c3d9").andExpect(status().isNoContent());

		assertThat(taskStatus(f.task)).isEqualTo("IN_TESTING");
		assertThat(countRows("SELECT count(*) FROM brain.test_rounds WHERE task_id = ? AND status = 'OPEN' "
				+ "AND tested_sha = 'a1b2c3d9'", f.task)).isEqualTo(1);
	}

	@Test
	void eachClaimGetsItsOwnGitHubTokenWhichIsRevokedWhenTheRunEnds() throws Exception {
		Fixture f = fixture();
		GITHUB.on("DELETE", "/installation/token", 204, "");
		UUID first = start(f, f.task).andReturn().runId();
		claim(first);
		finish(first, claimToken, "NEEDS_INPUT", "a1b2c3d9").andExpect(status().isNoContent());

		assertThat(GITHUB.requests("DELETE", "/installation/token")).hasSize(1);
		UUID second = start(f, f.task).andReturn().runId();
		claim(second);

		long workerTokens = GITHUB.requests("POST", "/app/installations/7/access_tokens").stream()
			.filter(request -> request.body().contains("\"contents\":\"write\"") && !request.body().contains("pull_requests"))
			.count();
		assertThat(workerTokens).isEqualTo(2);
		assertThat(second).isNotEqualTo(first);
	}

	@Test
	void aClaimThatFailsFreesTheWorkerSlot() throws Exception {
		Fixture f = fixture();
		UUID run = start(f, f.task).andReturn().runId();
		GITHUB.on("POST", "/app/installations/7/access_tokens", request -> request.body().contains("pull_requests")
				? new FakeGitHub.Reply(201, "{\"token\":\"ghs_test\",\"expires_at\":\"2999-01-01T00:00:00Z\"}")
				: new FakeGitHub.Reply(502, "{}"));
		String ticket = runner.started.get(runner.started.size() - 1).ticket();

		mvc.perform(post("/api/v1/worker/claim").contentType(MediaType.APPLICATION_JSON)
			.content("{\"runId\":\"" + run + "\",\"ticket\":\"" + ticket + "\"}"))
			.andExpect(status().isServiceUnavailable());

		assertThat(runStatus(run)).isEqualTo("FAILED GITHUB_ERROR");
		assertThat(runner.stopped).contains("container-" + run);
		UUID second = codingTask(f, "Another task");
		start(f, second).andExpect(status().isAccepted());
	}

	@Test
	void aFinishAtTheWrongCommitFailsTheRun() throws Exception {
		Fixture f = fixture();
		UUID run = start(f, f.task).andReturn().runId();
		String token = claim(run);
		GITHUB.on("GET", REPO + "/git/ref/heads/" + branch(f.task), 200, "{\"object\":{\"sha\":\"ffff0000\"}}");

		finish(run, token, "SUCCEEDED", "a1b2c3d9").andExpect(status().isNoContent());

		assertThat(runStatus(run)).isEqualTo("FAILED HEAD_MISMATCH");
		assertThat(taskStatus(f.task)).isEqualTo("TODO");
	}

	@Test
	void needsInputKeepsTheDraftAndGivesTheTaskBack() throws Exception {
		Fixture f = fixture();
		UUID run = start(f, f.task).andReturn().runId();
		String token = claim(run);

		finish(run, token, "NEEDS_INPUT", "a1b2c3d9").andExpect(status().isNoContent());

		assertThat(runStatus(run)).isEqualTo("NEEDS_INPUT null");
		assertThat(countRows("SELECT count(*) FROM brain.ai_runs WHERE id = ? AND reason = 'Which login provider?'", run))
			.isEqualTo(1);
		assertThat(taskStatus(f.task)).isEqualTo("TODO");
		assertThat(GITHUB.requests("POST", "/graphql")).isEmpty();
	}

	@Test
	void stopEndsTheRunAndTheWorker() throws Exception {
		Fixture f = fixture();
		UUID run = start(f, f.task).andReturn().runId();

		mvc.perform(post(ORGS + "/" + f.org + "/agent-runs/" + run + "/stop").with(as(f.viewer)))
			.andExpect(status().isForbidden());
		mvc.perform(post(ORGS + "/" + f.org + "/agent-runs/" + run + "/stop").with(as(f.member)))
			.andExpect(status().isNoContent());

		assertThat(runStatus(run)).isEqualTo("FAILED STOPPED");
		assertThat(runner.stopped).contains("container-" + run);
		assertThat(taskStatus(f.task)).isEqualTo("TODO");
		assertThat(countRows("SELECT count(*) FROM brain.audit_events WHERE organization_id = ? "
				+ "AND action = 'AGENT_RUN_STOPPED'", f.org)).isEqualTo(1);
		mvc.perform(post(ORGS + "/" + f.org + "/agent-runs/" + run + "/stop").with(as(f.member)))
			.andExpect(status().isConflict());
	}

	@Test
	void textRunsStillGoToTheAiService() throws Exception {
		Fixture f = fixture();
		UUID task = codingTask(f, "Draft only");
		mvc.perform(put(ORGS + "/" + f.org + "/tasks/" + task + "/contract").with(as(f.owner))
			.contentType(MediaType.APPLICATION_JSON)
			.content("{\"goal\":\"Draft\",\"acceptanceCriteria\":[\"Works\"],\"outputKind\":\"DRAFT_CODE\"}"))
			.andExpect(status().isCreated());

		start(f, task).andExpect(status().isAccepted());

		assertThat(runner.started).isEmpty();
		assertThat(GITHUB.requests("POST", REPO + "/pulls")).isEmpty();
	}

	private record Fixture(UUID owner, UUID org, UUID member, UUID viewer, UUID project, UUID backend, UUID agent,
			UUID task) {
	}

	private record Started(ResultActions result) {

		Started andExpect(org.springframework.test.web.servlet.ResultMatcher matcher) throws Exception {
			result.andExpect(matcher);
			return this;
		}

		Started andReturn() {
			return this;
		}

		UUID runId() throws Exception {
			return UUID.fromString(JsonPath.read(result.andReturn().getResponse().getContentAsString(), "$.id"));
		}

	}

	private Fixture fixture() throws Exception {
		UUID owner = seedProfile();
		String body = mvc.perform(post(ORGS).with(as(owner)).contentType(MediaType.APPLICATION_JSON)
			.content("{\"name\":\"Code\",\"slug\":\"code-" + UUID.randomUUID() + "\"}"))
			.andExpect(status().isCreated())
			.andReturn().getResponse().getContentAsString();
		UUID org = UUID.fromString(JsonPath.read(body, "$.id"));
		UUID backend = uuid("SELECT id FROM brain.job_roles WHERE organization_id = ? AND name = 'Backend'", org);
		UUID agent = uuid("SELECT id FROM brain.agent_definitions WHERE organization_id = ? AND key = 'BACKEND'", org);
		UUID project = seedProject(org, owner, "ACTIVE");
		execute("INSERT INTO brain.project_repositories (id, organization_id, project_id, github_owner, github_repo, "
				+ "github_repo_id, installation_id, default_branch, linked_by) VALUES (?, ?, ?, 'acme', 'shop', 42, 7, "
				+ "'main', ?)", UUID.randomUUID(), org, project, owner);
		Fixture f = new Fixture(owner, org, seedMember(org, "MEMBER"), seedMember(org, "VIEWER"), project, backend,
				agent, null);
		UUID task = codingTask(f, "Add login page");
		mvc.perform(put(ORGS + "/" + org + "/tasks/" + task + "/contract").with(as(owner))
			.contentType(MediaType.APPLICATION_JSON)
			.content("{\"goal\":\"Let people sign in\",\"acceptanceCriteria\":[\"A user can sign in\"],"
					+ "\"outputKind\":\"CODE_CHANGE\"}"))
			.andExpect(status().isCreated());
		return new Fixture(owner, org, f.member, f.viewer, project, backend, agent, task);
	}

	private UUID codingTask(Fixture f, String title) throws Exception {
		UUID task = UUID.randomUUID();
		execute("INSERT INTO brain.tasks (id, organization_id, project_id, title, status, created_by, "
				+ "responsible_job_role_id) VALUES (?, ?, ?, ?, 'TODO', ?, ?)", task, f.org, f.project, title, f.owner,
				f.backend);
		if (!title.equals("Add login page")) {
			mvc.perform(put(ORGS + "/" + f.org + "/tasks/" + task + "/contract").with(as(f.owner))
				.contentType(MediaType.APPLICATION_JSON)
				.content("{\"goal\":\"Goal\",\"acceptanceCriteria\":[\"Works\"],\"outputKind\":\"CODE_CHANGE\"}"))
				.andExpect(status().isCreated());
		}
		return task;
	}

	private void seedPullRequest(Fixture f, String branch, String state) throws Exception {
		execute("INSERT INTO brain.task_pull_requests (id, organization_id, project_id, task_id, repository_id, branch, "
				+ "number, url, state, head_sha) SELECT ?, ?, ?, ?, id, ?, 5, 'https://github.com/acme/shop/pull/5', ?, "
				+ "'old1' FROM brain.project_repositories WHERE project_id = ?", UUID.randomUUID(), f.org, f.project, f.task,
				branch, state, f.project);
	}

	private static String branch(UUID task) {
		return "pb/" + task.toString().substring(0, 8) + "-add-login-page";
	}

	private Started start(Fixture f, UUID task) throws Exception {
		return new Started(mvc.perform(post(ORGS + "/" + f.org + "/tasks/" + task + "/agent-runs").with(as(f.member))
			.contentType(MediaType.APPLICATION_JSON)
			.content("{\"agentId\":\"" + f.agent + "\"}")));
	}

	private String claim(UUID run) throws Exception {
		String ticket = runner.started.get(runner.started.size() - 1).ticket();
		String body = mvc.perform(post("/api/v1/worker/claim").contentType(MediaType.APPLICATION_JSON)
			.content("{\"runId\":\"" + run + "\",\"ticket\":\"" + ticket + "\"}"))
			.andExpect(status().isOk())
			.andReturn().getResponse().getContentAsString();
		claimToken = JsonPath.read(body, "$.runToken");
		return claimToken;
	}

	private String claimToken;

	private ResultActions finish(UUID run, String token, String outcome, String head) throws Exception {
		String body = """
				{"outcome":"%s","reason":%s,"headSha":"%s","summary":"Added a login page.",
				 "checks":[{"name":"test","command":"./mvnw -q -B test","passed":11,"total":12,"failed":1,
				            "outputTail":"1 test failed"}],
				 "criteriaReport":[{"criterion":"A user can sign in","met":true,"reason":"LoginTest passes"}]}
				""".formatted(outcome, outcome.equals("NEEDS_INPUT") ? "\"Which login provider?\"" : "null", head);
		return mvc.perform(post("/api/v1/worker/runs/" + run + "/finish").header("Authorization", "Bearer " + token)
			.contentType(MediaType.APPLICATION_JSON)
			.content(body));
	}

	private static String runStatus(UUID run) throws Exception {
		try (var admin = adminConnection();
				var statement = admin.prepareStatement("SELECT status, error_code FROM brain.ai_runs WHERE id = ?")) {
			statement.setObject(1, run);
			try (var rows = statement.executeQuery()) {
				rows.next();
				return rows.getString(1) + " " + rows.getString(2);
			}
		}
	}

	private static String taskStatus(UUID task) throws Exception {
		return text("SELECT status FROM brain.tasks WHERE id = ?", task);
	}

	private static UUID uuid(String sql, UUID param) throws Exception {
		return UUID.fromString(text(sql, param));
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

	private static String pull(int number, boolean draft, String head) {
		return "{\"number\":" + number + ",\"html_url\":\"https://github.com/acme/shop/pull/" + number
				+ "\",\"state\":\"open\",\"merged\":false,\"draft\":" + draft + ",\"head\":{\"sha\":\"" + head
				+ "\"},\"merge_commit_sha\":null,\"node_id\":\"PR_node" + number + "\"}";
	}

	@TestConfiguration
	static class Fakes {

		@Bean
		@Primary
		FakeRunner fakeWorkerRunner() {
			return new FakeRunner();
		}

		@Bean
		@Primary
		StubAi stubAgentAi() {
			return new StubAi();
		}

	}

	static class FakeRunner implements WorkerRunner {

		final List<WorkerStart> started = new CopyOnWriteArrayList<>();

		final List<String> stopped = new CopyOnWriteArrayList<>();

		volatile boolean fail;

		@Override
		public String start(WorkerStart start) {
			if (fail) {
				throw new WorkerStartException("test");
			}
			started.add(start);
			return "container-" + start.runId();
		}

		@Override
		public void stop(String handle) {
			stopped.add(handle);
		}

		@Override
		public boolean isAlive(String handle) {
			return true;
		}

	}

	static class StubAi implements AgentAiClient {

		final List<AgentRunRequest> requests = new CopyOnWriteArrayList<>();

		@Override
		public AgentRunResponse run(AgentRunRequest request, Consumer<AgentStepEvent> onStep) {
			requests.add(request);
			return new AgentRunResponse("NEEDS_INPUT", null, "Stub", null, List.of(),
					new Usage("groq", "cheap", "p", 1, 1));
		}

		@Override
		public ContractDraft draftContract(DraftRequest request) {
			throw new UnsupportedOperationException();
		}

	}

}
