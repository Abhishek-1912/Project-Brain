package com.projectbrain;

import static org.assertj.core.api.Assertions.assertThat;
import static org.hamcrest.Matchers.contains;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.delete;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.get;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.patch;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.post;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.put;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.jsonPath;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.status;

import java.util.List;
import java.util.UUID;
import java.util.concurrent.CopyOnWriteArrayList;
import java.util.concurrent.CountDownLatch;
import java.util.concurrent.Executors;
import java.util.concurrent.TimeUnit;
import java.util.function.BiFunction;
import java.util.function.Consumer;

import com.jayway.jsonpath.JsonPath;
import com.projectbrain.agent.AgentAiClient;
import com.projectbrain.agent.AgentAiException;
import com.projectbrain.agent.AgentRunRecovery;
import com.projectbrain.identity.api.AccessTokenResolver;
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
@Import(AgentRunApiTest.StubConfig.class)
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
class AgentRunApiTest extends TeamApiTestBase {

	private static final String BUSY_TASK = "An agent is working on this task.";

	@Autowired
	private MockMvc mvc;

	@Autowired
	private StubAi ai;

	@Autowired
	private AgentRunRecovery recovery;

	@Autowired
	private AccessTokenResolver tokens;

	@BeforeEach
	void resetStub() {
		ai.reset();
	}

	@AfterEach
	void releaseStub() {
		ai.release.countDown();
	}

	@Test
	void aRunIsRefusedAtThePlanLimitAndAllowedWhenUnlimited() throws Exception {
		Fixture f = fixture();
		execute("UPDATE brain.organization_subscriptions SET limit_overrides = CAST(? AS jsonb) WHERE organization_id = ?",
				"{\"agentRunsPerMonth\": 0}", f.org);
		start(f, f.member, f.task, f.agent).andExpect(status().isConflict())
			.andExpect(jsonPath("$.code").value("PLAN_LIMIT_REACHED"))
			.andExpect(jsonPath("$.limit").value("agentRunsPerMonth"))
			.andExpect(jsonPath("$.used").value(0));
		assertThat(taskStatus(f.task)).isEqualTo("TODO");
		execute("UPDATE brain.organization_subscriptions SET limit_overrides = CAST(? AS jsonb) WHERE organization_id = ?",
				"{\"agentRunsPerMonth\": null}", f.org);
		ai.pause();
		start(f, f.member, f.task, f.agent).andExpect(status().isAccepted());
	}

	@Test
	void startingARunWhenTheOrganizationIsReadOnlyIsRefused() throws Exception {
		Fixture f = fixture();
		execute("UPDATE brain.organization_subscriptions SET status = 'SUSPENDED' WHERE organization_id = ?", f.org);
		start(f, f.member, f.task, f.agent).andExpect(status().isForbidden())
			.andExpect(jsonPath("$.code").value("ORGANIZATION_READ_ONLY"));
	}

	@Test
	void aTaskWaitsForItsPrerequisiteToBeDone() throws Exception {
		Fixture f = fixture();
		UUID first = task(f, "TODO", f.backend, true);
		execute("INSERT INTO brain.task_dependencies (organization_id, task_id, depends_on_task_id) VALUES (?, ?, ?)",
				f.org, f.task, first);
		start(f, f.member, f.task, f.agent).andExpect(status().isConflict())
			.andExpect(jsonPath("$.detail").value(org.hamcrest.Matchers.containsString("This task waits for")));
		execute("UPDATE brain.tasks SET status = 'DONE' WHERE id = ?", first);
		ai.pause();
		start(f, f.member, f.task, f.agent).andExpect(status().isAccepted());
	}

	@Test
	void startingARunAcceptsItAndMovesTheTask() throws Exception {
		Fixture f = fixture();
		ai.pause();

		String body = start(f, f.member, f.task, f.agent).andExpect(status().isAccepted())
			.andExpect(jsonPath("$.taskId").value(f.task.toString()))
			.andExpect(jsonPath("$.agentId").value(f.agent.toString()))
			.andExpect(jsonPath("$.agentName").value("Backend agent"))
			.andExpect(jsonPath("$.agentVersion").value(1))
			.andExpect(jsonPath("$.contractVersion").value(1))
			.andReturn().getResponse().getContentAsString();

		assertThat(taskStatus(f.task)).isEqualTo("IN_PROGRESS");
		assertThat(countRows("""
				SELECT count(*) FROM brain.ai_runs
				WHERE id = ? AND run_type = 'AGENT' AND previous_task_status = 'TODO' AND requested_by = ?
				""", runId(body), f.member)).isEqualTo(1);
		assertThat(audits(f, "AGENT_RUN_STARTED")).isEqualTo(1);
	}

	@Test
	void theRequestCarriesEverythingTheAgentNeeds() throws Exception {
		Fixture f = fixture();
		rejection(f, "Check the party size", "10 minutes");
		rejection(f, "Handle a full restaurant", "5 minutes");
		ai.pause();

		UUID run = runId(start(f, f.owner, f.task, f.agent).andReturn().getResponse().getContentAsString());
		ai.awaitStart();
		AgentAiClient.AgentRunRequest request = ai.requests.get(0);

		assertThat(request.runId()).isEqualTo(run);
		assertThat(request.projectId()).isEqualTo(f.project);
		assertThat(request.provider()).isEqualTo("groq");
		assertThat(request.model()).isEqualTo("cheap");
		assertThat(request.rolePrompt()).contains("Backend agent");
		assertThat(request.allowedTools()).hasSize(7).doesNotContain("create_task", "ask_project");
		assertThat(request.outputKind()).isEqualTo("DRAFT_CODE");
		assertThat(request.contract().goal()).isEqualTo("Let guests book");
		assertThat(request.contract().acceptanceCriteria()).containsExactly("A booking is saved");
		assertThat(request.rejectionComments()).containsExactly("Check the party size", "Handle a full restaurant");
		assertThat(request.stepCap()).isEqualTo(20);
		assertThat(request.timeCapSeconds()).isEqualTo(900);
		assertThat(request.mcpUrl()).isEqualTo("http://localhost:8080/mcp");
		assertThat(request.toString()).doesNotContain(request.mcpToken());
		assertThat(tokens.resolve(request.mcpToken())).hasValueSatisfying(token -> {
			assertThat(token.runId()).isEqualTo(run);
			assertThat(token.userId()).isEqualTo(f.owner);
			assertThat(token.allowedTools()).hasSize(7);
		});
		ai.release.countDown();
		awaitRun(run, "NEEDS_INPUT");
		assertThat(tokens.resolve(request.mcpToken())).isEmpty();
		assertThat(countRows("SELECT count(*) FROM brain.access_tokens WHERE ai_run_id = ? AND revoked_at IS NOT NULL",
				run)).isEqualTo(1);
	}

	@Test
	void tokenCapIsTheSmallestOfAgentLimitCostAndBudget() throws Exception {
		Fixture f = fixture();

		// $0.50 buys 250,000 tokens at $2 a million, so the agent's 60,000 is the smallest.
		assertThat(capOfNextRun(f, f.agent)).isEqualTo(60_000);

		addVersion(f, f.agent, "0.01");
		assertThat(capOfNextRun(f, f.agent)).isEqualTo(5_000);

		execute("INSERT INTO brain.organization_budgets (organization_id, monthly_token_limit) VALUES (?, 3000)",
				f.org);
		long used = ids("SELECT COALESCE(SUM(input_tokens + output_tokens), 0) FROM brain.ai_runs WHERE organization_id = ?",
				f.org);
		assertThat(capOfNextRun(f, f.agent)).isEqualTo(3000 - used);
	}

	@Test
	void stepsTokensAndCostShowWhileTheRunIsStillGoing() throws Exception {
		Fixture f = fixture();
		ai.behaviour = (request, onStep) -> {
			onStep.accept(step(1, 1000, 500));
			ai.started.countDown();
			await(ai.release);
			return result("LIMIT_REACHED", "TOKEN_CAP", "The token limit for this run was reached.", 1000, 500,
					List.of(step(1, 1000, 500).step()));
		};

		UUID run = runId(start(f, f.owner, f.task, f.agent).andReturn().getResponse().getContentAsString());
		ai.awaitStart();

		run(f, f.viewer, run)
			.andExpect(jsonPath("$.status").value("RUNNING"))
			.andExpect(jsonPath("$.stepsUsed").value(1))
			.andExpect(jsonPath("$.steps[0].kind").value("MODEL"))
			.andExpect(jsonPath("$.steps[0].step").value(1))
			.andExpect(jsonPath("$.inputTokens").value(1000))
			.andExpect(jsonPath("$.outputTokens").value(500))
			.andExpect(jsonPath("$.costUsd").value(0.002))
			.andExpect(jsonPath("$.model").value("cheap"));
		mvc.perform(get(ORGS + "/" + f.org + "/usage").with(as(f.owner)))
			.andExpect(jsonPath("$.month.tokens").value(1500))
			.andExpect(jsonPath("$.month.costUsd").value(0.002));

		ai.release.countDown();
		awaitRun(run, "LIMIT_REACHED");
		run(f, f.owner, run)
			.andExpect(jsonPath("$.errorCode").value("TOKEN_CAP"))
			.andExpect(jsonPath("$.reason").value("The token limit for this run was reached."))
			.andExpect(jsonPath("$.stepsUsed").value(1))
			.andExpect(jsonPath("$.steps.length()").value(1))
			.andExpect(jsonPath("$.costUsd").value(0.002))
			.andExpect(jsonPath("$.finishedAt").isNotEmpty());
		assertThat(taskStatus(f.task)).isEqualTo("TODO");
		assertThat(activeTokens(run)).isZero();
		assertThat(audits(f, "AGENT_RUN_FAILED")).isEqualTo(1);
		mvc.perform(get(runsUrl(f, f.task)).with(as(f.viewer)))
			.andExpect(jsonPath("$.length()").value(1))
			.andExpect(jsonPath("$[0].id").value(run.toString()))
			.andExpect(jsonPath("$[0].status").value("LIMIT_REACHED"));
	}

	@Test
	void needsInputSavesTheReasonAndRestoresTheTask() throws Exception {
		Fixture f = fixture();
		ai.behaviour = (request, onStep) -> result("NEEDS_INPUT", null, "Which payment provider?", 200, 100,
				List.of(step(1, 200, 100).step()));

		UUID run = runId(start(f, f.owner, f.task, f.agent).andReturn().getResponse().getContentAsString());
		awaitRun(run, "NEEDS_INPUT");

		run(f, f.owner, run)
			.andExpect(jsonPath("$.reason").value("Which payment provider?"))
			.andExpect(jsonPath("$.errorCode").doesNotExist())
			// A step that only arrived with the result is kept too.
			.andExpect(jsonPath("$.steps.length()").value(1))
			.andExpect(jsonPath("$.costUsd").value(0.0004));
		assertThat(taskStatus(f.task)).isEqualTo("TODO");
		assertThat(activeTokens(run)).isZero();
		assertThat(countRows("""
				SELECT count(*) FROM brain.audit_events
				WHERE organization_id = ? AND metadata::text LIKE '%payment%'
				""", f.org)).isZero();
	}

	@Test
	void anUnreadableStepDoesNotLeaveTheTaskStuck() throws Exception {
		Fixture f = fixture();
		var odd = new AgentAiClient.Step(1, "THOUGHT", null, null, 0, 0, 0, "OK");
		ai.behaviour = (request, onStep) -> {
			onStep.accept(new AgentAiClient.AgentStepEvent(odd,
					new AgentAiClient.Usage("groq", "cheap", "agent-1", 200, 100)));
			return result("NEEDS_INPUT", null, "More detail", 200, 100, List.of(odd, step(2, 200, 100).step()));
		};

		UUID run = runId(start(f, f.owner, f.task, f.agent).andReturn().getResponse().getContentAsString());
		awaitRun(run, "NEEDS_INPUT");

		run(f, f.owner, run).andExpect(jsonPath("$.steps.length()").value(1))
			.andExpect(jsonPath("$.inputTokens").value(200));
		assertThat(taskStatus(f.task)).isEqualTo("TODO");
	}

	@Test
	void aBrokenStreamFailsTheRunAndKeepsWhatWasSpent() throws Exception {
		Fixture f = fixture();
		ai.behaviour = (request, onStep) -> {
			onStep.accept(step(1, 1000, 500));
			throw new AgentAiException("PROVIDER_ERROR");
		};

		UUID run = runId(start(f, f.owner, f.task, f.agent).andReturn().getResponse().getContentAsString());
		awaitRun(run, "FAILED");

		run(f, f.owner, run)
			.andExpect(jsonPath("$.errorCode").value("PROVIDER_ERROR"))
			.andExpect(jsonPath("$.inputTokens").value(1000))
			.andExpect(jsonPath("$.costUsd").value(0.002))
			.andExpect(jsonPath("$.steps.length()").value(1));
		assertThat(taskStatus(f.task)).isEqualTo("TODO");
		assertThat(activeTokens(run)).isZero();
	}

	@Test
	void aPersonRemovedMidRunStillGetsAFinishedRun() throws Exception {
		Fixture f = fixture();
		ai.pause();
		UUID run = runId(start(f, f.member, f.task, f.agent).andReturn().getResponse().getContentAsString());
		ai.awaitStart();

		execute("DELETE FROM brain.organization_members WHERE organization_id = ? AND user_id = ?", f.org, f.member);
		ai.release.countDown();

		awaitRun(run, "NEEDS_INPUT");
		assertThat(taskStatus(f.task)).isEqualTo("TODO");
		assertThat(activeTokens(run)).isZero();
	}

	@Test
	void startIsRefusedWithTheRightReason() throws Exception {
		Fixture f = fixture();
		Fixture other = fixture();
		UUID architect = agent(f, "ARCHITECT");

		start(f, f.viewer, f.task, f.agent).andExpect(status().isForbidden());
		start(f, f.owner, UUID.randomUUID(), f.agent).andExpect(status().isNotFound());
		start(f, f.owner, other.task, f.agent).andExpect(status().isNotFound());
		for (String blocked : List.of("DONE", "IN_REVIEW")) {
			UUID task = task(f, blocked, f.backend, true);
			start(f, f.owner, task, f.agent).andExpect(status().isConflict());
		}
		UUID noRole = task(f, "TODO", null, false);
		start(f, f.owner, noRole, f.agent).andExpect(status().isConflict());
		UUID noContract = task(f, "TODO", f.backend, false);
		start(f, f.owner, noContract, f.agent).andExpect(status().isConflict())
			.andExpect(jsonPath("$.detail").value("Add a contract first."));
		start(f, f.owner, f.task, architect).andExpect(status().isUnprocessableContent());
		start(f, f.owner, f.task, UUID.randomUUID()).andExpect(status().isUnprocessableContent());
		start(f, f.owner, f.task, other.agent).andExpect(status().isUnprocessableContent());
		UUID mismatched = task(f, "TODO", f.backend, false);
		contract(f, mismatched, "PLAN");
		start(f, f.owner, mismatched, f.agent).andExpect(status().isUnprocessableContent());
		mvc.perform(patch(ORGS + "/" + f.org + "/agents/" + f.agent).with(as(f.owner))
			.contentType(MediaType.APPLICATION_JSON)
			.content("{\"active\":false}"));
		start(f, f.owner, f.task, f.agent).andExpect(status().isUnprocessableContent());
		assertThat(countRows("SELECT count(*) FROM brain.ai_runs WHERE organization_id = ?", f.org)).isZero();
		assertThat(taskStatus(f.task)).isEqualTo("TODO");
	}

	@Test
	void anAgentRunsAnyKindInItsSet() throws Exception {
		Fixture f = fixture();
		UUID writer = createAgent(f, "CUSTOM_WRITER", "\"outputKind\":\"DOCUMENT\",\"outputKinds\":[\"DOCUMENT\",\"DRAFT_CODE\"]");
		UUID planner = createAgent(f, "CUSTOM_PLANNER", "\"outputKind\":\"PLAN\"");

		start(f, f.owner, f.task, planner).andExpect(status().isUnprocessableContent());
		start(f, f.owner, f.task, writer).andExpect(status().isAccepted());
	}

	@Test
	void anAgentWhoseModelIsNoLongerListedCannotRun() throws Exception {
		Fixture f = fixture();
		// A saved version naming a model that has since been removed from the configured list.
		UUID version = UUID.randomUUID();
		execute("""
				INSERT INTO brain.agent_definition_versions (id, organization_id, agent_id, version, role_prompt,
				    allowed_tools, provider, model, output_kind, created_by)
				VALUES (?, ?, ?, 2, 'Prompt', ARRAY['list_tasks'], 'groq', 'removed-model', 'DRAFT_CODE', ?)
				""", version, f.org, f.agent, f.owner);
		execute("UPDATE brain.agent_definitions SET current_version_id = ? WHERE id = ?", version, f.agent);

		start(f, f.owner, f.task, f.agent).andExpect(status().isUnprocessableContent())
			.andExpect(jsonPath("$.detail")
				.value("This agent's model is no longer available. Edit the agent to choose one."));

		assertThat(countRows("SELECT count(*) FROM brain.ai_runs WHERE organization_id = ?", f.org)).isZero();
		assertThat(taskStatus(f.task)).isEqualTo("TODO");
		assertThat(ai.requests).isEmpty();
	}

	@Test
	void archivedProjectAndUsedUpBudgetAreRefused() throws Exception {
		Fixture f = fixture();
		execute("INSERT INTO brain.organization_budgets (organization_id, monthly_limit_usd) VALUES (?, 0)", f.org);
		start(f, f.owner, f.task, f.agent).andExpect(status().isConflict())
			.andExpect(jsonPath("$.detail", org.hamcrest.Matchers.containsString("budget")));
		execute("UPDATE brain.organization_budgets SET monthly_limit_usd = 5 WHERE organization_id = ?", f.org);
		execute("UPDATE brain.projects SET status = 'ARCHIVED' WHERE id = ?", f.project);
		start(f, f.owner, f.task, f.agent).andExpect(status().isConflict());
		assertThat(countRows("SELECT count(*) FROM brain.ai_runs WHERE organization_id = ?", f.org)).isZero();
	}

	@Test
	void onlyOneOfTwoSimultaneousStartsWins() throws Exception {
		Fixture f = fixture();
		ai.pause();
		var pool = Executors.newFixedThreadPool(2);
		try {
			CountDownLatch go = new CountDownLatch(1);
			var attempts = java.util.stream.IntStream.range(0, 2).mapToObj(i -> pool.submit(() -> {
				await(go);
				return start(f, f.owner, f.task, f.agent).andReturn().getResponse().getStatus();
			})).toList();
			go.countDown();

			assertThat(List.of(attempts.get(0).get(10, TimeUnit.SECONDS), attempts.get(1).get(10, TimeUnit.SECONDS)))
				.containsExactlyInAnyOrder(202, 409);
		}
		finally {
			pool.shutdown();
		}
		assertThat(countRows("SELECT count(*) FROM brain.ai_runs WHERE task_id = ?", f.task)).isEqualTo(1);
	}

	@Test
	void duringARunTheStatusCannotBeChangedByHand() throws Exception {
		Fixture f = fixture();
		ai.pause();
		start(f, f.owner, f.task, f.agent).andExpect(status().isAccepted());
		ai.awaitStart();
		long version = ids("SELECT version FROM brain.tasks WHERE id = ?", f.task);
		String task = ORGS + "/" + f.org + "/tasks/" + f.task;

		mvc.perform(patch(task).with(as(f.owner))
			.contentType(MediaType.APPLICATION_JSON)
			.content("{\"status\":\"TODO\",\"version\":" + version + "}"))
			.andExpect(status().isConflict())
			.andExpect(jsonPath("$.detail").value(BUSY_TASK));
		for (String action : List.of("submit", "approve", "reject", "withdraw", "reopen")) {
			mvc.perform(post(task + "/" + action).with(as(f.owner))
				.contentType(MediaType.APPLICATION_JSON)
				.content("{\"version\":" + version + ",\"comment\":\"No\"}"))
				.andExpect(status().isConflict())
				.andExpect(jsonPath("$.detail").value(BUSY_TASK));
		}
		mvc.perform(delete(task).with(as(f.owner)))
			.andExpect(status().isConflict())
			.andExpect(jsonPath("$.detail").value(BUSY_TASK));
		mvc.perform(patch(task).with(as(f.owner))
			.contentType(MediaType.APPLICATION_JSON)
			.content("{\"title\":\"New title\",\"version\":" + version + "}"))
			.andExpect(status().isOk());

		ai.release.countDown();
	}

	@Test
	void recoveryFinishesRunsLeftByAStoppedServer() throws Exception {
		Fixture f = fixture();
		ai.pause();
		UUID run = runId(start(f, f.owner, f.task, f.agent).andReturn().getResponse().getContentAsString());
		ai.awaitStart();

		assertThat(recovery.recover()).isGreaterThanOrEqualTo(1);

		run(f, f.owner, run).andExpect(jsonPath("$.status").value("FAILED"))
			.andExpect(jsonPath("$.errorCode").value("ABANDONED"));
		assertThat(taskStatus(f.task)).isEqualTo("TODO");
		assertThat(activeTokens(run)).isZero();
		assertThat(audits(f, "AGENT_RUN_FAILED")).isEqualTo(1);
		// The late answer of the abandoned call changes nothing, and the task can run again.
		ai.release.countDown();
		ai.reset();
		start(f, f.owner, f.task, f.agent).andExpect(status().isAccepted());
		run(f, f.owner, run).andExpect(jsonPath("$.status").value("FAILED"));
	}

	@Test
	void contractDraftIsPricedAndNotSaved() throws Exception {
		Fixture f = fixture();
		UUID task = task(f, "TODO", f.backend, false);
		ai.draft = new AgentAiClient.ContractDraft("Book tables", List.of("Saved"), "DRAFT_CODE", List.of("booking"),
				new AgentAiClient.Usage("groq", "cheap", "contract-draft-v1", 1000, 500));

		draft(f, f.member, task).andExpect(status().isOk())
			.andExpect(jsonPath("$.goal").value("Book tables"))
			.andExpect(jsonPath("$.acceptanceCriteria", contains("Saved")))
			.andExpect(jsonPath("$.outputKind").value("DRAFT_CODE"))
			.andExpect(jsonPath("$.inputs.searches", contains("booking")))
			.andExpect(jsonPath("$.inputs.storyIds.length()").value(0));

		AgentAiClient.DraftRequest sent = ai.drafts.get(0);
		assertThat(sent.jobRole()).isEqualTo("Backend");
		assertThat(sent.model()).isEqualTo("cheap");
		assertThat(sent.outputKinds()).containsExactly("DRAFT_CODE");
		assertThat(sent.task().title()).isEqualTo("Book a table");
		assertThat(countRows("""
				SELECT count(*) FROM brain.ai_runs
				WHERE organization_id = ? AND run_type = 'CONTRACT_DRAFT' AND status = 'SUCCEEDED' AND cost_usd = 0.002
				""", f.org)).isEqualTo(1);
		assertThat(countRows("SELECT count(*) FROM brain.task_contracts WHERE task_id = ?", task)).isZero();
	}

	@Test
	void failedContractDraftRecordsItsCost() throws Exception {
		Fixture f = fixture();
		ai.draftFailure = new AgentAiException("INVALID_OUTPUT",
				new AgentAiClient.Usage("groq", "cheap", "contract-draft-v1", 1000, 500));

		draft(f, f.owner, f.task).andExpect(status().isServiceUnavailable());

		assertThat(countRows("""
				SELECT count(*) FROM brain.ai_runs
				WHERE organization_id = ? AND run_type = 'CONTRACT_DRAFT' AND status = 'FAILED'
				  AND error_code = 'INVALID_OUTPUT' AND cost_usd = 0.002
				""", f.org)).isEqualTo(1);
	}

	@Test
	void contractDraftIsRefusedWhenItShouldBe() throws Exception {
		Fixture f = fixture();

		draft(f, f.viewer, f.task).andExpect(status().isForbidden());
		draft(f, f.owner, task(f, "TODO", null, false)).andExpect(status().isConflict());
		execute("INSERT INTO brain.organization_budgets (organization_id, monthly_token_limit) VALUES (?, 0)", f.org);
		draft(f, f.owner, f.task).andExpect(status().isConflict());
		assertThat(ai.drafts).isEmpty();
	}

	@Test
	void anotherOrganizationCannotSeeRuns() throws Exception {
		Fixture f = fixture();
		Fixture other = fixture();
		UUID run = runId(start(f, f.owner, f.task, f.agent).andReturn().getResponse().getContentAsString());
		awaitRun(run, "NEEDS_INPUT");

		run(other, other.owner, run).andExpect(status().isNotFound());
		run(f, other.owner, run).andExpect(status().isNotFound());
		mvc.perform(get(runsUrl(other, f.task)).with(as(other.owner))).andExpect(status().isNotFound());
		draft(other, other.owner, f.task).andExpect(status().isNotFound());
	}

	private record Fixture(UUID owner, UUID org, UUID member, UUID viewer, UUID project, UUID backend, UUID agent,
			UUID task) {
	}

	/** An organization with its standard agents, and a Todo task with a contract. */
	private Fixture fixture() throws Exception {
		UUID owner = seedProfile();
		String body = mvc.perform(post(ORGS).with(as(owner))
			.contentType(MediaType.APPLICATION_JSON)
			.content("{\"name\":\"Runs\",\"slug\":\"runs-" + UUID.randomUUID() + "\"}"))
			.andExpect(status().isCreated())
			.andReturn().getResponse().getContentAsString();
		UUID org = UUID.fromString(JsonPath.read(body, "$.id"));
		UUID backend = uuid("SELECT id FROM brain.job_roles WHERE organization_id = ? AND name = 'Backend'", org);
		UUID agent = uuid("SELECT id FROM brain.agent_definitions WHERE organization_id = ? AND key = 'BACKEND'", org);
		Fixture f = new Fixture(owner, org, seedMember(org, "MEMBER"), seedMember(org, "VIEWER"),
				seedProject(org, owner, "ACTIVE"), backend, agent, null);
		return new Fixture(owner, org, f.member, f.viewer, f.project, backend, agent, task(f, "TODO", backend, true));
	}

	private UUID task(Fixture f, String taskStatus, UUID role, boolean withContract) throws Exception {
		UUID task = UUID.randomUUID();
		execute("""
				INSERT INTO brain.tasks (id, organization_id, project_id, title, status, created_by, responsible_job_role_id)
				VALUES (?, ?, ?, 'Book a table', ?, ?, ?)
				""", task, f.org, f.project, taskStatus, f.owner, role);
		if (withContract) {
			contract(f, task, "DRAFT_CODE");
		}
		return task;
	}

	private void contract(Fixture f, UUID task, String outputKind) throws Exception {
		mvc.perform(put(ORGS + "/" + f.org + "/tasks/" + task + "/contract").with(as(f.owner))
			.contentType(MediaType.APPLICATION_JSON)
			.content("{\"goal\":\"Let guests book\",\"acceptanceCriteria\":[\"A booking is saved\"],\"outputKind\":\""
					+ outputKind + "\"}"))
			.andExpect(status().isCreated());
	}

	private UUID createAgent(Fixture f, String key, String kinds) throws Exception {
		String body = mvc.perform(post(ORGS + "/" + f.org + "/agents").with(as(f.owner))
			.contentType(MediaType.APPLICATION_JSON)
			.content("{\"key\":\"" + key + "\",\"name\":\"" + key + "\",\"approverJobRoleId\":\"" + f.backend
					+ "\",\"version\":{\"rolePrompt\":\"Agent\",\"allowedTools\":[\"list_tasks\"],"
					+ "\"provider\":\"groq\",\"model\":\"cheap\"," + kinds + "}}"))
			.andExpect(status().isCreated())
			.andReturn().getResponse().getContentAsString();
		return UUID.fromString(JsonPath.read(body, "$.id"));
	}

	private void addVersion(Fixture f, UUID agent, String maxCost) throws Exception {
		mvc.perform(post(ORGS + "/" + f.org + "/agents/" + agent + "/versions").with(as(f.owner))
			.contentType(MediaType.APPLICATION_JSON)
			.content("{\"rolePrompt\":\"Backend agent\",\"allowedTools\":[\"list_tasks\"],\"provider\":\"groq\","
					+ "\"model\":\"cheap\",\"outputKind\":\"DRAFT_CODE\",\"maxCostUsdPerRun\":" + maxCost + "}"))
			.andExpect(status().isCreated());
	}

	private long capOfNextRun(Fixture f, UUID agent) throws Exception {
		ai.reset();
		UUID run = runId(start(f, f.owner, f.task, agent).andExpect(status().isAccepted())
			.andReturn().getResponse().getContentAsString());
		awaitRun(run, "NEEDS_INPUT");
		return ai.requests.get(0).tokenCap();
	}

	private static void rejection(Fixture f, String comment, String ago) throws Exception {
		execute("INSERT INTO brain.task_reviews (id, organization_id, project_id, task_id, task_version, action, "
				+ "actor_id, job_role_id, approval_basis, comment, created_at) VALUES (?, ?, ?, ?, 0, 'REJECTED', ?, ?, "
				+ "'ROLE_HOLDER', ?, now() - interval '" + ago + "')", UUID.randomUUID(), f.org, f.project, f.task,
				f.owner, f.backend, comment);
	}

	private static UUID agent(Fixture f, String key) throws Exception {
		try (var connection = adminConnection(); var statement = connection.prepareStatement(
				"SELECT id FROM brain.agent_definitions WHERE organization_id = ? AND key = ?")) {
			statement.setObject(1, f.org);
			statement.setString(2, key);
			try (var rows = statement.executeQuery()) {
				rows.next();
				return rows.getObject(1, UUID.class);
			}
		}
	}

	private ResultActions start(Fixture f, UUID user, UUID task, UUID agent) throws Exception {
		return mvc.perform(post(runsUrl(f, task)).with(as(user))
			.contentType(MediaType.APPLICATION_JSON)
			.content("{\"agentId\":\"" + agent + "\"}"));
	}

	private ResultActions run(Fixture f, UUID user, UUID run) throws Exception {
		return mvc.perform(get(ORGS + "/" + f.org + "/agent-runs/" + run).with(as(user)));
	}

	private ResultActions draft(Fixture f, UUID user, UUID task) throws Exception {
		return mvc.perform(post(ORGS + "/" + f.org + "/tasks/" + task + "/contract/draft").with(as(user)));
	}

	private static String runsUrl(Fixture f, UUID task) {
		return ORGS + "/" + f.org + "/tasks/" + task + "/agent-runs";
	}

	private static UUID runId(String body) {
		return UUID.fromString(JsonPath.read(body, "$.id"));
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

	private static long audits(Fixture f, String action) throws Exception {
		return countRows("SELECT count(*) FROM brain.audit_events WHERE organization_id = ? AND action = ?", f.org,
				action);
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

	private static long ids(String sql, UUID param) throws Exception {
		return countRows(sql, param);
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

	private static AgentAiClient.AgentStepEvent step(int number, int input, int output) {
		return new AgentAiClient.AgentStepEvent(
				new AgentAiClient.Step(number, "MODEL", null, null, input, output, 5, "OK"),
				new AgentAiClient.Usage("groq", "cheap", "agent-1", input, output));
	}

	private static AgentAiClient.AgentRunResponse result(String runStatus, String code, String reason, int input,
			int output, List<AgentAiClient.Step> steps) {
		return new AgentAiClient.AgentRunResponse(runStatus, code, reason, null, steps,
				new AgentAiClient.Usage("groq", "cheap", "agent-1", input, output));
	}

	private static void await(CountDownLatch latch) {
		try {
			if (!latch.await(10, TimeUnit.SECONDS)) {
				throw new AgentAiException("PROVIDER_TIMEOUT");
			}
		}
		catch (InterruptedException ex) {
			Thread.currentThread().interrupt();
			throw new AgentAiException("PROVIDER_TIMEOUT");
		}
	}

	@TestConfiguration
	static class StubConfig {

		@Bean
		@Primary
		StubAi stubAgentAi() {
			return new StubAi();
		}

	}

	static class StubAi implements AgentAiClient {

		final List<AgentRunRequest> requests = new CopyOnWriteArrayList<>();

		final List<DraftRequest> drafts = new CopyOnWriteArrayList<>();

		volatile BiFunction<AgentRunRequest, Consumer<AgentStepEvent>, AgentRunResponse> behaviour;

		volatile CountDownLatch started;

		volatile CountDownLatch release = new CountDownLatch(1);

		volatile ContractDraft draft;

		volatile AgentAiException draftFailure;

		void reset() {
			requests.clear();
			drafts.clear();
			draft = null;
			draftFailure = null;
			started = new CountDownLatch(1);
			release = new CountDownLatch(1);
			behaviour = (request, onStep) -> new AgentRunResponse("NEEDS_INPUT", null, "More detail", null, List.of(),
					new Usage("groq", "cheap", "agent-1", 0, 0));
		}

		/** The next run waits for release, then needs input. */
		void pause() {
			var answer = behaviour;
			behaviour = (request, onStep) -> {
				started.countDown();
				await(release);
				return answer.apply(request, onStep);
			};
		}

		void awaitStart() {
			await(started);
		}

		@Override
		public AgentRunResponse run(AgentRunRequest request, Consumer<AgentStepEvent> onStep) {
			requests.add(request);
			return behaviour.apply(request, onStep);
		}

		@Override
		public ContractDraft draftContract(DraftRequest request) {
			drafts.add(request);
			if (draftFailure != null) {
				throw draftFailure;
			}
			return draft;
		}

	}

}
