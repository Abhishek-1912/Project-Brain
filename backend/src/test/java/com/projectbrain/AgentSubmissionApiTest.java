package com.projectbrain;

import static org.assertj.core.api.Assertions.assertThat;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.get;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.post;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.put;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.jsonPath;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.status;

import java.util.List;
import java.util.UUID;
import java.util.concurrent.CopyOnWriteArrayList;
import java.util.concurrent.CountDownLatch;
import java.util.concurrent.TimeUnit;
import java.util.function.Consumer;

import com.jayway.jsonpath.JsonPath;
import com.projectbrain.agent.AgentAiClient;
import com.projectbrain.support.TeamApiTestBase;
import org.junit.jupiter.api.AfterEach;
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
import org.springframework.test.context.TestPropertySource;
import org.springframework.test.web.servlet.MockMvc;
import org.springframework.test.web.servlet.ResultActions;
import tools.jackson.databind.json.JsonMapper;

@SpringBootTest
@AutoConfigureMockMvc
@Import(AgentSubmissionApiTest.StubConfig.class)
@TestPropertySource(properties = { "SUPABASE_URL=http://127.0.0.1:1", "APP_CORS_ALLOWED_ORIGINS=http://localhost:5173",
		"AI_PROVIDER=groq",
		"projectbrain.ai.models[0].provider=groq", "projectbrain.ai.models[0].model=strong",
		"projectbrain.ai.models[0].display-name=Strong", "projectbrain.ai.models[0].billing-tier=PAID",
		"projectbrain.ai.models[0].input-usd-per-million=1", "projectbrain.ai.models[0].output-usd-per-million=2",
		"projectbrain.ai.models[0].tier=STRONG",
		"projectbrain.ai.models[1].provider=groq", "projectbrain.ai.models[1].model=cheap",
		"projectbrain.ai.models[1].display-name=Cheap", "projectbrain.ai.models[1].billing-tier=PAID",
		"projectbrain.ai.models[1].input-usd-per-million=1", "projectbrain.ai.models[1].output-usd-per-million=2",
		"projectbrain.ai.models[1].tier=CHEAP" })
class AgentSubmissionApiTest extends TeamApiTestBase {

	private static final String GOOD = """
			{"summary":"Booking drafted","plan":["Add a route"],"sections":[],"testCases":[],"tasks":[],
			 "files":[{"path":"src/Booking.java","language":"java","content":"class Booking {}"}],
			 "criteria":[{"criterion":"A booking is saved","met":true,"reason":"Route added"}]}
			""";

	@Autowired
	private MockMvc mvc;

	@Autowired
	private StubAi ai;

	@BeforeEach
	void resetStub() {
		ai.requests.clear();
		ai.content = GOOD;
		ai.hold = null;
	}

	@AfterEach
	void releaseStub() {
		if (ai.hold != null) {
			ai.hold.countDown();
		}
	}

	@Test
	void aSubmissionPutsTheTaskInReviewAsThePersonWhoPressedRun() throws Exception {
		Fixture f = fixture();

		UUID run = runToEnd(f, f.member, "SUCCEEDED");

		assertThat(taskStatus(f.task)).isEqualTo("IN_REVIEW");
		assertThat(countRows("""
				SELECT count(*) FROM brain.task_reviews r JOIN brain.tasks t ON t.id = r.task_id
				WHERE r.task_id = ? AND r.action = 'SUBMITTED' AND r.actor_id = ? AND r.agent_run_id = ?
				  AND r.task_version = t.version
				""", f.task, f.member, run)).isEqualTo(1);
		run(f, f.viewer, run)
			.andExpect(jsonPath("$.status").value("SUCCEEDED"))
			.andExpect(jsonPath("$.costUsd").value(0.002))
			.andExpect(jsonPath("$.steps.length()").value(1))
			.andExpect(jsonPath("$.submission.outputKind").value("DRAFT_CODE"))
			.andExpect(jsonPath("$.submission.contractVersion").value(1))
			.andExpect(jsonPath("$.submission.content.files[0].path").value("src/Booking.java"))
			.andExpect(jsonPath("$.submission.criteriaReport[0].met").value(true))
			.andExpect(jsonPath("$.submission.checkResults.length()").value(5))
			.andExpect(jsonPath("$.submission.checkResults[?(@.passed == false)]").isEmpty());
		assertThat(activeTokens(run)).isZero();
		for (String action : List.of("AGENT_RUN_SUCCEEDED", "TASK_SUBMITTED")) {
			assertThat(countRows(
					"SELECT count(*) FROM brain.audit_events WHERE organization_id = ? AND action = ? AND actor_id = ?",
					f.org, action, f.member)).as(action).isEqualTo(1);
		}
		assertThat(countRows(
				"SELECT count(*) FROM brain.audit_events WHERE organization_id = ? AND metadata::text LIKE '%class Booking%'",
				f.org)).isZero();
		mvc.perform(get(taskUrl(f) + "/reviews").with(as(f.viewer)))
			.andExpect(jsonPath("$.items[0].agentRun.runId").value(run.toString()))
			.andExpect(jsonPath("$.items[0].agentRun.agentName").value("Backend agent"))
			.andExpect(jsonPath("$.items[0].agentRun.provider").value("groq"))
			.andExpect(jsonPath("$.items[0].agentRun.model").value("cheap"));
		mvc.perform(get(ORGS + "/" + f.org + "/reviews/mine").with(as(f.owner)))
			.andExpect(jsonPath("$.items[0].agentRun.runId").value(run.toString()))
			.andExpect(jsonPath("$.items[0].agentRun.agentName").value("Backend agent"))
			.andExpect(jsonPath("$.items[0].submittedBy").value(f.member.toString()));
	}

	@Test
	void failedChecksAreShownButDoNotHideTheWork() throws Exception {
		Fixture f = fixture();
		ai.content = GOOD.replace("src/Booking.java", "../outside.java")
			.replace("\"criterion\":\"A booking is saved\"", "\"criterion\":\"Something else\"");

		UUID run = runToEnd(f, f.owner, "SUCCEEDED");

		assertThat(taskStatus(f.task)).isEqualTo("IN_REVIEW");
		String body = run(f, f.owner, run).andReturn().getResponse().getContentAsString();
		assertThat((List<String>) JsonPath.read(body, "$.submission.checkResults[?(@.passed == false)].name"))
			.containsExactly("CRITERIA_ANSWERED", "SAFE_PATHS");
	}

	@Test
	void anInvalidSubmissionFailsTheRunAndGivesTheTaskBack() throws Exception {
		Fixture f = fixture();
		for (String bad : List.of(GOOD.replaceAll("\"files\":\\[[^\\]]*\\]", "\"files\":[]"),
				GOOD.replace("Booking drafted", "a\\u0000b"), "{}")) {
			ai.content = bad;

			UUID run = runToEnd(f, f.owner, "FAILED");

			run(f, f.owner, run).andExpect(jsonPath("$.errorCode").value("INVALID_OUTPUT"))
				.andExpect(jsonPath("$.inputTokens").value(1000))
				.andExpect(jsonPath("$.steps.length()").value(1))
				.andExpect(jsonPath("$.submission").doesNotExist());
			assertThat(taskStatus(f.task)).isEqualTo("TODO");
			assertThat(activeTokens(run)).isZero();
		}
		assertThat(countRows("SELECT count(*) FROM brain.task_reviews WHERE task_id = ?", f.task)).isZero();
		assertThat(countRows("SELECT count(*) FROM brain.agent_submissions WHERE organization_id = ?", f.org)).isZero();
	}

	@Test
	void theRoleHolderApprovesAndOthersCannot() throws Exception {
		Fixture f = fixture();
		UUID reviewer = seedMember(f.org, "MEMBER");
		assignJobRole(f.org, f.project, reviewer, f.backend, f.owner);
		runToEnd(f, f.member, "SUCCEEDED");

		review(f, f.member, "approve", null).andExpect(status().isForbidden());
		review(f, f.owner, "approve", null).andExpect(status().isForbidden());
		review(f, reviewer, "approve", null).andExpect(status().isOk());

		assertThat(taskStatus(f.task)).isEqualTo("DONE");
		assertThat(decisions(f, reviewer, "APPROVED", "ROLE_HOLDER", false)).isEqualTo(1);
	}

	@Test
	void theOwnerApprovesWhenNobodyHoldsTheRole() throws Exception {
		Fixture f = fixture();
		runToEnd(f, f.member, "SUCCEEDED");

		review(f, f.owner, "approve", null).andExpect(status().isOk());

		assertThat(decisions(f, f.owner, "APPROVED", "OWNER_FALLBACK", false)).isEqualTo(1);
	}

	@Test
	void approvingYourOwnRunFollowsTheSelfApprovalSetting() throws Exception {
		Fixture f = fixture();
		assignJobRole(f.org, f.project, f.member, f.backend, f.owner);
		runToEnd(f, f.member, "SUCCEEDED");
		execute("UPDATE brain.organizations SET allow_self_approval = false WHERE id = ?", f.org);

		review(f, f.member, "approve", null).andExpect(status().isForbidden());

		execute("UPDATE brain.organizations SET allow_self_approval = true WHERE id = ?", f.org);
		review(f, f.member, "approve", null).andExpect(status().isOk());
		assertThat(decisions(f, f.member, "APPROVED", "ROLE_HOLDER", true)).isEqualTo(1);
	}

	@Test
	void theNextRunReceivesTheRejectionComment() throws Exception {
		Fixture f = fixture();
		runToEnd(f, f.member, "SUCCEEDED");
		review(f, f.owner, "reject", "Check the party size").andExpect(status().isOk());
		assertThat(taskStatus(f.task)).isEqualTo("IN_PROGRESS");

		UUID second = runToEnd(f, f.member, "SUCCEEDED");

		assertThat(ai.requests.get(1).rejectionComments()).containsExactly("Check the party size");
		mvc.perform(get(ORGS + "/" + f.org + "/reviews/mine").with(as(f.owner)))
			.andExpect(jsonPath("$.items[0].agentRun.runId").value(second.toString()));
	}

	@Test
	void anAgentSubmissionCanBeWithdrawn() throws Exception {
		Fixture f = fixture();
		UUID run = runToEnd(f, f.member, "SUCCEEDED");

		review(f, f.member, "withdraw", null).andExpect(status().isOk());

		assertThat(taskStatus(f.task)).isEqualTo("IN_PROGRESS");
		run(f, f.owner, run).andExpect(jsonPath("$.submission.content.summary").value("Booking drafted"));
	}

	@Test
	void aPersonWhoLostAccessDuringTheRunSubmitsNothing() throws Exception {
		Fixture f = fixture();
		ai.hold = new CountDownLatch(1);
		ai.started = new CountDownLatch(1);
		UUID run = start(f, f.member);
		assertThat(ai.started.await(5, TimeUnit.SECONDS)).isTrue();

		execute("UPDATE brain.organization_members SET role = 'VIEWER' WHERE organization_id = ? AND user_id = ?", f.org,
				f.member);
		ai.hold.countDown();
		awaitRun(run, "FAILED");

		run(f, f.owner, run).andExpect(jsonPath("$.errorCode").value("ACCESS_REVOKED"))
			.andExpect(jsonPath("$.inputTokens").value(1000))
			.andExpect(jsonPath("$.submission").doesNotExist());
		assertThat(taskStatus(f.task)).isEqualTo("TODO");
		assertThat(activeTokens(run)).isZero();
	}

	@Test
	void aProjectArchivedDuringTheRunTakesNoSubmission() throws Exception {
		Fixture f = fixture();
		ai.hold = new CountDownLatch(1);
		ai.started = new CountDownLatch(1);
		UUID run = start(f, f.owner);
		assertThat(ai.started.await(5, TimeUnit.SECONDS)).isTrue();

		execute("UPDATE brain.projects SET status = 'ARCHIVED' WHERE id = ?", f.project);
		ai.hold.countDown();
		awaitRun(run, "FAILED");

		run(f, f.owner, run).andExpect(jsonPath("$.errorCode").value("PROJECT_ARCHIVED"));
		assertThat(taskStatus(f.task)).isEqualTo("TODO");
	}

	private record Fixture(UUID owner, UUID org, UUID member, UUID viewer, UUID project, UUID backend, UUID agent,
			UUID task) {
	}

	private Fixture fixture() throws Exception {
		UUID owner = seedProfile();
		String body = mvc.perform(post(ORGS).with(as(owner))
			.contentType(MediaType.APPLICATION_JSON)
			.content("{\"name\":\"Work\",\"slug\":\"work-" + UUID.randomUUID() + "\"}"))
			.andExpect(status().isCreated())
			.andReturn().getResponse().getContentAsString();
		UUID org = UUID.fromString(JsonPath.read(body, "$.id"));
		UUID backend = uuid("SELECT id FROM brain.job_roles WHERE organization_id = ? AND name = 'Backend'", org);
		UUID agent = uuid("SELECT id FROM brain.agent_definitions WHERE organization_id = ? AND key = 'BACKEND'", org);
		UUID member = seedMember(org, "MEMBER");
		UUID viewer = seedMember(org, "VIEWER");
		UUID project = seedProject(org, owner, "ACTIVE");
		UUID task = UUID.randomUUID();
		execute("""
				INSERT INTO brain.tasks (id, organization_id, project_id, title, status, created_by, responsible_job_role_id)
				VALUES (?, ?, ?, 'Book a table', 'TODO', ?, ?)
				""", task, org, project, owner, backend);
		Fixture f = new Fixture(owner, org, member, viewer, project, backend, agent, task);
		mvc.perform(put(taskUrl(f) + "/contract").with(as(owner))
			.contentType(MediaType.APPLICATION_JSON)
			.content("{\"goal\":\"Let guests book\",\"acceptanceCriteria\":[\"A booking is saved\"],\"outputKind\":\"DRAFT_CODE\"}"))
			.andExpect(status().isCreated());
		return f;
	}

	private UUID start(Fixture f, UUID user) throws Exception {
		String body = mvc.perform(post(taskUrl(f) + "/agent-runs").with(as(user))
			.contentType(MediaType.APPLICATION_JSON)
			.content("{\"agentId\":\"" + f.agent + "\"}"))
			.andExpect(status().isAccepted())
			.andReturn().getResponse().getContentAsString();
		return UUID.fromString(JsonPath.read(body, "$.id"));
	}

	private UUID runToEnd(Fixture f, UUID user, String expected) throws Exception {
		UUID run = start(f, user);
		awaitRun(run, expected);
		return run;
	}

	private ResultActions run(Fixture f, UUID user, UUID run) throws Exception {
		return mvc.perform(get(ORGS + "/" + f.org + "/agent-runs/" + run).with(as(user)));
	}

	private ResultActions review(Fixture f, UUID user, String action, String comment) throws Exception {
		long version = countRows("SELECT version FROM brain.tasks WHERE id = ?", f.task);
		String text = comment == null ? "" : ",\"comment\":\"" + comment + "\"";
		return mvc.perform(post(taskUrl(f) + "/" + action).with(as(user))
			.contentType(MediaType.APPLICATION_JSON)
			.content("{\"version\":" + version + text + "}"));
	}

	private static long decisions(Fixture f, UUID actor, String action, String basis, boolean self) throws Exception {
		return countRows("SELECT count(*) FROM brain.task_reviews WHERE task_id = ? AND actor_id = ? AND action = ? "
				+ "AND approval_basis = ? AND self_approved = ?", f.task, actor, action, basis, self);
	}

	private static String taskUrl(Fixture f) {
		return ORGS + "/" + f.org + "/tasks/" + f.task;
	}

	private static void awaitRun(UUID run, String expected) throws Exception {
		long deadline = System.currentTimeMillis() + 5000;
		while (countRows("SELECT count(*) FROM brain.ai_runs WHERE id = ? AND status = ?", run, expected) == 0) {
			assertThat(System.currentTimeMillis()).as("run reaches " + expected).isLessThan(deadline);
			Thread.sleep(20);
		}
	}

	private static long activeTokens(UUID run) throws Exception {
		return countRows("SELECT count(*) FROM brain.access_tokens WHERE ai_run_id = ? AND revoked_at IS NULL", run);
	}

	private static String taskStatus(UUID task) throws Exception {
		try (var connection = adminConnection();
				var statement = connection.prepareStatement("SELECT status FROM brain.tasks WHERE id = ?")) {
			statement.setObject(1, task);
			try (var rows = statement.executeQuery()) {
				rows.next();
				return rows.getString(1);
			}
		}
	}

	private static UUID uuid(String sql, UUID param) throws Exception {
		try (var connection = adminConnection(); var statement = connection.prepareStatement(sql)) {
			statement.setObject(1, param);
			try (var rows = statement.executeQuery()) {
				rows.next();
				return rows.getObject(1, UUID.class);
			}
		}
	}

	@TestConfiguration
	static class StubConfig {

		@Bean
		@Primary
		StubAi submittingAgentAi() {
			return new StubAi();
		}

	}

	static class StubAi implements AgentAiClient {

		final List<AgentRunRequest> requests = new CopyOnWriteArrayList<>();

		volatile String content;

		volatile CountDownLatch hold;

		volatile CountDownLatch started;

		@Override
		public AgentRunResponse run(AgentRunRequest request, Consumer<AgentStepEvent> onStep) {
			requests.add(request);
			CountDownLatch wait = hold;
			if (wait != null) {
				started.countDown();
				try {
					wait.await(10, TimeUnit.SECONDS);
				}
				catch (InterruptedException ex) {
					Thread.currentThread().interrupt();
				}
			}
			Step step = new Step(1, "MODEL", null, null, 1000, 500, 5, "OK");
			return new AgentRunResponse("SUBMITTED", null, null, JsonMapper.builder().build().readTree(content),
					List.of(step), new Usage("groq", "cheap", "agent-1", 1000, 500));
		}

		@Override
		public ContractDraft draftContract(DraftRequest request) {
			throw new UnsupportedOperationException();
		}

	}

}
