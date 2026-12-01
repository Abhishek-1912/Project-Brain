package com.projectbrain.delivery;

import static com.projectbrain.support.GitHubTestSupport.GITHUB;
import static org.assertj.core.api.Assertions.assertThat;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.get;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.post;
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
import tools.jackson.databind.json.JsonMapper;

/** The QA agent in a testing round: in the worker on the pull request branch, or as a text run. */
@SpringBootTest
@AutoConfigureMockMvc
@Import(QaRunTest.Fakes.class)
@TestPropertySource(properties = { "SUPABASE_URL=http://127.0.0.1:1", "APP_CORS_ALLOWED_ORIGINS=http://localhost:5173",
		"AI_PROVIDER=groq", "projectbrain.worker.watchdog-enabled=false", "projectbrain.github.watch-enabled=false",
		"projectbrain.ai.models[0].provider=groq", "projectbrain.ai.models[0].model=strong",
		"projectbrain.ai.models[0].display-name=Strong", "projectbrain.ai.models[0].billing-tier=FREE",
		"projectbrain.ai.models[0].input-usd-per-million=0", "projectbrain.ai.models[0].output-usd-per-million=0",
		"projectbrain.ai.models[0].tier=STRONG",
		"projectbrain.ai.models[1].provider=groq", "projectbrain.ai.models[1].model=cheap",
		"projectbrain.ai.models[1].display-name=Cheap", "projectbrain.ai.models[1].billing-tier=FREE",
		"projectbrain.ai.models[1].input-usd-per-million=0", "projectbrain.ai.models[1].output-usd-per-million=0",
		"projectbrain.ai.models[1].tier=CHEAP" })
class QaRunTest extends TeamApiTestBase {

	private static final String REPO = "/repos/acme/shop";

	private static final String START = "start11";

	private static final String HEAD = "a1b2c3d9";

	private static final String QA_HEAD = "fedcba98";

	@Autowired
	private MockMvc mvc;

	@Autowired
	private CodingRunApiTest.FakeRunner runner;

	@Autowired
	private QaAi ai;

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
		GITHUB.on("GET", REPO + "/pulls/5", 200, pull(QA_HEAD))
			.on("POST", "/graphql", 200, "{\"data\":{}}")
			.on("POST", REPO + "/issues/5/comments", 201, "{}")
			;
		branchIs(START);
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
		ai.next = null;
	}

	@Test
	void onlyATaskInTestingCanBeTested() throws Exception {
		Fixture f = fixture(true);
		execute("UPDATE brain.tasks SET status = 'TODO' WHERE id = ?", f.task);
		qaRun(f).andExpect(status().isConflict())
			.andExpect(jsonPath("$.detail").value("Only a task in testing can be tested by the QA agent."));
	}

	@Test
	void theQaAgentMustExist() throws Exception {
		Fixture f = fixture(true);
		execute("UPDATE brain.agent_definitions SET active = false WHERE organization_id = ? AND key = 'QA'", f.org);
		qaRun(f).andExpect(status().isUnprocessableContent())
			.andExpect(jsonPath("$.detail").value("Add an active QA agent first."));
	}

	@Test
	void aCodeRunWorksOnTheSameBranchWithoutChangingTheTask() throws Exception {
		Fixture f = fixture(true);
		UUID run = runId(qaRun(f).andExpect(status().isAccepted()));

		assertThat(text("SELECT status FROM brain.tasks WHERE id = ?", f.task)).isEqualTo("IN_TESTING");
		assertThat(text("SELECT run_mode || ' ' || previous_task_status FROM brain.ai_runs WHERE id = ?", run))
			.isEqualTo("QA IN_TESTING");
		assertThat(text("SELECT qa_run_id::text FROM brain.test_rounds WHERE id = ?", f.round)).isEqualTo(run.toString());
		assertThat(runner.started).hasSize(1);
		assertThat(GITHUB.requests("POST", "/graphql")).isEmpty();
		mvc.perform(get(ORGS + "/" + f.org + "/agent-runs/" + run).with(as(f.owner)))
			.andExpect(jsonPath("$.mode").value("QA"));
		mvc.perform(get(ORGS + "/" + f.org + "/agent-activity").with(as(f.owner)))
			.andExpect(jsonPath("$..[?(@.runId == '" + run + "')].mode").value("QA"));

		String claim = claim(run);
		assertThat((String) JsonPath.read(claim, "$.mode")).isEqualTo("QA");
		assertThat((String) JsonPath.read(claim, "$.baseSha")).isEqualTo(START);
	}

	@Test
	void aFinishedCodeRunRecordsResultsAndCases() throws Exception {
		Fixture f = fixture(true);
		seedCase(f, "Kept person case", "PERSON");
		seedCase(f, "Old agent case", "AGENT");
		UUID run = runId(qaRun(f));
		String token = JsonPath.read(claim(run), "$.runToken");
		compareGives("src/test/java/LoginTest.java");

		finish(run, token).andExpect(status().isNoContent());

		assertThat(text("SELECT status || ' ' || coalesce(error_code, '-') FROM brain.ai_runs WHERE id = ?", run))
			.isEqualTo("SUCCEEDED -");
		assertThat(text("SELECT status FROM brain.tasks WHERE id = ?", f.task)).isEqualTo("IN_TESTING");
		assertThat(text("SELECT tested_sha || ' ' || tests_passed || ' ' || tests_failed FROM brain.test_rounds "
				+ "WHERE id = ?", f.round)).isEqualTo(QA_HEAD + " 11 1");
		assertThat(countRows("SELECT count(*) FROM brain.test_cases WHERE round_id = ? AND source = 'PERSON'", f.round))
			.isEqualTo(1);
		assertThat(countRows("SELECT count(*) FROM brain.test_cases WHERE round_id = ? AND title = 'Old agent case'",
				f.round)).isZero();
		assertThat(countRows("SELECT count(*) FROM brain.test_cases WHERE round_id = ? AND title = 'Wrong password' "
				+ "AND source = 'AGENT' AND result = 'PENDING'", f.round)).isEqualTo(1);
		assertThat(countRows("SELECT count(*) FROM brain.agent_submissions WHERE ai_run_id = ?", run)).isZero();
		assertThat(GITHUB.requests("POST", "/graphql")).isEmpty();
		assertThat(runner.stopped).contains("container-" + run);
	}

	@Test
	void aCodeRunThatChangedProductCodeFailsTheRound() throws Exception {
		Fixture f = fixture(true);
		UUID run = runId(qaRun(f));
		String token = JsonPath.read(claim(run), "$.runToken");
		compareGives("src/test/java/LoginTest.java", "src/main/java/Login.java");

		finish(run, token).andExpect(status().isNoContent());

		assertThat(text("SELECT status || ' ' || error_code FROM brain.ai_runs WHERE id = ?", run))
			.isEqualTo("FAILED QA_CHANGED_PRODUCT_CODE");
		assertThat(text("SELECT status FROM brain.test_rounds WHERE id = ?", f.round)).isEqualTo("FAILED");
		assertThat(text("SELECT note FROM brain.test_rounds WHERE id = ?", f.round))
			.contains("QA agent changed non-test files").contains("src/main/java/Login.java");
		assertThat(text("SELECT status FROM brain.tasks WHERE id = ?", f.task)).isEqualTo("IN_PROGRESS");
	}

	@Test
	void aQaRunIsCheckedFromTheHeadItStartedAt() throws Exception {
		Fixture f = fixture(true);
		// A developer pushed a fix after the round began, before the QA agent started.
		branchIs("b0b0b0b");
		UUID run = runId(qaRun(f));
		String claim = claim(run);
		assertThat((String) JsonPath.read(claim, "$.baseSha")).isEqualTo("b0b0b0b");
		GITHUB.on("GET", REPO + "/compare/b0b0b0b..." + QA_HEAD, 200,
				"{\"files\":[{\"filename\":\"src/test/java/LoginTest.java\",\"status\":\"added\"}]}");

		finish(run, JsonPath.read(claim, "$.runToken")).andExpect(status().isNoContent());

		assertThat(text("SELECT status FROM brain.ai_runs WHERE id = ?", run)).isEqualTo("SUCCEEDED");
		assertThat(text("SELECT status || ' ' || coalesce(qa_base_sha, 'checked') FROM brain.test_rounds WHERE id = ?",
				f.round)).isEqualTo("OPEN checked");
	}

	@Test
	void aQaRunThatEndsEarlyIsStillCheckedForProductChanges() throws Exception {
		Fixture f = fixture(true);
		UUID run = runId(qaRun(f));
		String token = JsonPath.read(claim(run), "$.runToken");
		branchIs(QA_HEAD);
		compareGives("src/main/java/Login.java");

		finishFailed(run, token).andExpect(status().isNoContent());

		assertThat(text("SELECT status FROM brain.test_rounds WHERE id = ?", f.round)).isEqualTo("FAILED");
		assertThat(text("SELECT status FROM brain.tasks WHERE id = ?", f.task)).isEqualTo("IN_PROGRESS");
	}

	@Test
	void aStoppedQaRunIsCheckedToo() throws Exception {
		Fixture f = fixture(true);
		UUID run = runId(qaRun(f));
		claim(run);
		branchIs(QA_HEAD);
		compareGives("src/main/java/Login.java");

		mvc.perform(post(ORGS + "/" + f.org + "/agent-runs/" + run + "/stop").with(as(f.owner)))
			.andExpect(status().is2xxSuccessful());

		assertThat(text("SELECT status FROM brain.test_rounds WHERE id = ?", f.round)).isEqualTo("FAILED");
	}

	@Test
	void anEarlyEndWithOnlyTestsMovesTheTestedCommit() throws Exception {
		Fixture f = fixture(true);
		UUID run = runId(qaRun(f));
		String token = JsonPath.read(claim(run), "$.runToken");
		branchIs(QA_HEAD);
		compareGives("src/test/java/LoginTest.java");

		finishFailed(run, token).andExpect(status().isNoContent());

		assertThat(text("SELECT status || ' ' || tested_sha || ' ' || coalesce(qa_base_sha, 'checked') "
				+ "FROM brain.test_rounds WHERE id = ?", f.round)).isEqualTo("OPEN " + QA_HEAD + " checked");
		passTesting(f).andExpect(status().isOk());
	}

	@Test
	void passingFirstChecksAQaRunThatWasNeverChecked() throws Exception {
		Fixture f = fixture(true);
		// As after a server restart: the run ended without its commits being looked at.
		execute("UPDATE brain.test_rounds SET qa_base_sha = ? WHERE id = ?", START, f.round);
		GITHUB.on("GET", REPO + "/compare/" + START + "..." + QA_HEAD, 502, "{}");
		branchIs(QA_HEAD);

		passTesting(f).andExpect(status().isConflict())
			.andExpect(jsonPath("$.detail").value("Could not check what the QA agent changed. Try again."));
		assertThat(text("SELECT status FROM brain.test_rounds WHERE id = ?", f.round)).isEqualTo("OPEN");

		compareGives("src/main/java/Login.java");
		passTesting(f).andExpect(status().isConflict())
			.andExpect(jsonPath("$.detail")
				.value("Files other than tests changed since the QA run began. The testing round was failed."));
		assertThat(text("SELECT status FROM brain.test_rounds WHERE id = ?", f.round)).isEqualTo("FAILED");
		assertThat(text("SELECT status FROM brain.tasks WHERE id = ?", f.task)).isEqualTo("IN_PROGRESS");
	}

	@Test
	void aTextRunWritesTestCasesIntoTheRound() throws Exception {
		Fixture f = fixture(false);
		ai.next = new AgentAiClient.AgentRunResponse("SUBMITTED", null, null, json.readTree("""
				{"summary":"Cases","testCases":[{"title":"Log in","steps":["Open","Sign in"],"expected":"Home page"}],
				 "criteria":[{"criterion":"Works","met":true,"reason":"ok"}]}
				"""), List.of(), new AgentAiClient.Usage("groq", "cheap", "p", 1, 1));

		UUID run = runId(qaRun(f).andExpect(status().isAccepted()));
		awaitRun(run, "SUCCEEDED");

		assertThat(ai.requests.get(0).outputKind()).isEqualTo("TEST_CASES");
		assertThat(text("SELECT status FROM brain.tasks WHERE id = ?", f.task)).isEqualTo("IN_TESTING");
		assertThat(text("SELECT title || '|' || steps || '|' || expected_result FROM brain.test_cases WHERE round_id = ?",
				f.round)).isEqualTo("Log in|Open\nSign in|Home page");
		assertThat(countRows("SELECT count(*) FROM brain.agent_submissions WHERE ai_run_id = ?", run)).isZero();
	}

	private final JsonMapper json = JsonMapper.builder().build();

	private ResultActions qaRun(Fixture f) throws Exception {
		return mvc.perform(post(ORGS + "/" + f.org + "/tasks/" + f.task + "/test-rounds/current/qa-run").with(as(f.owner)));
	}

	private static void branchIs(String sha) {
		GITHUB.on("GET", REPO + "/git/ref/heads/pb/abc-login", 200, "{\"object\":{\"sha\":\"" + sha + "\"}}");
	}

	private ResultActions finishFailed(UUID run, String token) throws Exception {
		return mvc.perform(post("/api/v1/worker/runs/" + run + "/finish").header("Authorization", "Bearer " + token)
			.contentType(MediaType.APPLICATION_JSON)
			.content("{\"outcome\":\"LIMIT_REACHED\",\"headSha\":\"" + QA_HEAD
					+ "\",\"checks\":[],\"criteriaReport\":[]}"));
	}

	private ResultActions passTesting(Fixture f) throws Exception {
		return mvc.perform(post(ORGS + "/" + f.org + "/tasks/" + f.task + "/test-rounds/current/sign-off")
			.with(as(f.owner))
			.contentType(MediaType.APPLICATION_JSON)
			.content("{\"outcome\":\"PASSED\",\"headSha\":\"" + QA_HEAD + "\",\"version\":"
					+ countRows("SELECT version FROM brain.test_rounds WHERE id = ?", f.round) + "}"));
	}

	private String claim(UUID run) throws Exception {
		String ticket = runner.started.get(runner.started.size() - 1).ticket();
		return mvc.perform(post("/api/v1/worker/claim").contentType(MediaType.APPLICATION_JSON)
			.content("{\"runId\":\"" + run + "\",\"ticket\":\"" + ticket + "\"}"))
			.andExpect(status().isOk())
			.andReturn().getResponse().getContentAsString();
	}

	private ResultActions finish(UUID run, String token) throws Exception {
		branchIs(QA_HEAD);
		String body = """
				{"outcome":"SUCCEEDED","headSha":"%s","summary":"Added tests.",
				 "checks":[{"name":"test","command":"./mvnw -q -B test","passed":11,"total":12,"failed":1,
				            "outputTail":"1 test failed"}],
				 "criteriaReport":[],
				 "testCases":[{"title":"Wrong password","steps":"Type a wrong password","expectedResult":"An error"}]}
				""".formatted(QA_HEAD);
		return mvc.perform(post("/api/v1/worker/runs/" + run + "/finish").header("Authorization", "Bearer " + token)
			.contentType(MediaType.APPLICATION_JSON)
			.content(body));
	}

	private static void compareGives(String... paths) {
		StringBuilder files = new StringBuilder();
		for (String path : paths) {
			files.append(files.isEmpty() ? "" : ",")
				.append("{\"filename\":\"" + path + "\",\"status\":\"added\",\"additions\":1,\"deletions\":0}");
		}
		GITHUB.on("GET", REPO + "/compare/" + START + "..." + QA_HEAD, 200, "{\"files\":[" + files + "]}");
	}

	private static UUID runId(ResultActions actions) throws Exception {
		return UUID.fromString(JsonPath.read(actions.andReturn().getResponse().getContentAsString(), "$.id"));
	}

	private static void awaitRun(UUID run, String expected) throws Exception {
		long deadline = System.currentTimeMillis() + 5000;
		while (countRows("SELECT count(*) FROM brain.ai_runs WHERE id = ? AND status = ?", run, expected) == 0) {
			assertThat(System.currentTimeMillis())
				.as("run reaches " + expected + " but is "
						+ text("SELECT status || ' ' || coalesce(error_code, '-') FROM brain.ai_runs WHERE id = ?", run))
				.isLessThan(deadline);
			Thread.sleep(20);
		}
	}

	private record Fixture(UUID owner, UUID org, UUID task, UUID round) {
	}

	/** A task in testing with an open round, in an organization with the standard agents. */
	private Fixture fixture(boolean withPullRequest) throws Exception {
		UUID owner = seedProfile();
		String body = mvc.perform(post(ORGS).with(as(owner)).contentType(MediaType.APPLICATION_JSON)
			.content("{\"name\":\"Code\",\"slug\":\"qa-" + UUID.randomUUID() + "\"}"))
			.andExpect(status().isCreated())
			.andReturn().getResponse().getContentAsString();
		UUID org = UUID.fromString(JsonPath.read(body, "$.id"));
		UUID backend = uuid("SELECT id FROM brain.job_roles WHERE organization_id = ? AND name = 'Backend'", org);
		UUID project = seedProject(org, owner, "ACTIVE");
		UUID task = UUID.randomUUID();
		execute("INSERT INTO brain.tasks (id, organization_id, project_id, title, status, created_by, "
				+ "responsible_job_role_id) VALUES (?, ?, ?, 'Add login', 'IN_TESTING', ?, ?)", task, org, project, owner,
				backend);
		execute("INSERT INTO brain.task_contracts (id, organization_id, project_id, task_id, version, goal, "
				+ "acceptance_criteria, output_kind, checks, created_by) VALUES (?, ?, ?, ?, 1, 'Add login', "
				+ "'[\"Works\"]'::jsonb, ?, ARRAY[]::text[], ?)", UUID.randomUUID(), org, project, task,
				withPullRequest ? "CODE_CHANGE" : "PLAN", owner);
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
				withPullRequest ? HEAD : null, withPullRequest ? START : null);
		return new Fixture(owner, org, task, round);
	}

	private static void seedCase(Fixture f, String title, String source) throws Exception {
		execute("INSERT INTO brain.test_cases (id, organization_id, round_id, position, title, result, source) "
				+ "VALUES (?, ?, ?, (SELECT count(*) FROM brain.test_cases WHERE round_id = ?), ?, 'PENDING', ?)",
				UUID.randomUUID(), f.org, f.round, f.round, title, source);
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

	private static String pull(String head) {
		return "{\"number\":5,\"html_url\":\"https://github.com/acme/shop/pull/5\",\"state\":\"open\",\"merged\":false,"
				+ "\"draft\":false,\"head\":{\"sha\":\"" + head + "\"},\"merge_commit_sha\":null,\"node_id\":\"PR_node5\"}";
	}

	@TestConfiguration
	static class Fakes {

		@Bean
		@Primary
		CodingRunApiTest.FakeRunner qaWorkerRunner() {
			return new CodingRunApiTest.FakeRunner();
		}

		@Bean
		@Primary
		QaAi qaAgentAi() {
			return new QaAi();
		}

	}

	static class QaAi implements AgentAiClient {

		final List<AgentRunRequest> requests = new CopyOnWriteArrayList<>();

		volatile AgentRunResponse next;

		@Override
		public AgentRunResponse run(AgentRunRequest request, Consumer<AgentStepEvent> onStep) {
			requests.add(request);
			return next != null ? next
					: new AgentRunResponse("NEEDS_INPUT", null, "Stub", null, List.of(), new Usage("groq", "cheap", "p", 1, 1));
		}

		@Override
		public ContractDraft draftContract(DraftRequest request) {
			throw new UnsupportedOperationException();
		}

	}

}
