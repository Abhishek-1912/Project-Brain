package com.projectbrain;

import static org.assertj.core.api.Assertions.assertThat;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.get;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.jsonPath;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.status;

import java.util.List;
import java.util.UUID;

import com.jayway.jsonpath.JsonPath;
import com.projectbrain.support.TeamApiTestBase;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.test.context.SpringBootTest;
import org.springframework.boot.webmvc.test.autoconfigure.AutoConfigureMockMvc;
import org.springframework.test.context.TestPropertySource;
import org.springframework.test.web.servlet.MockMvc;
import org.springframework.test.web.servlet.ResultActions;

@SpringBootTest
@AutoConfigureMockMvc
@TestPropertySource(properties = { "SUPABASE_URL=http://127.0.0.1:1", "APP_CORS_ALLOWED_ORIGINS=http://localhost:5173" })
class AgentActivityApiTest extends TeamApiTestBase {

	@Autowired
	private MockMvc mvc;

	@Test
	void listsWorkInProgressAndRunsStillWaitingForInput() throws Exception {
		Fixture f = fixture();
		UUID queued = run(f, task(f, "IN_PROGRESS", "Queued task"), "QUEUED", "3 minutes");
		UUID running = run(f, task(f, "IN_PROGRESS", "Running task"), "RUNNING", "2 minutes");
		UUID waiting = run(f, task(f, "TODO", "Waiting task"), "NEEDS_INPUT", "1 minute");
		for (String ended : List.of("SUCCEEDED", "FAILED", "LIMIT_REACHED")) {
			run(f, task(f, "TODO", ended + " task"), ended, "1 minute");
		}
		UUID retried = task(f, "TODO", "Retried task");
		run(f, retried, "NEEDS_INPUT", "10 minutes");
		run(f, retried, "SUCCEEDED", "5 minutes");
		run(f, task(f, "DONE", "Done task"), "NEEDS_INPUT", "1 minute");
		UUID deleted = task(f, "TODO", "Deleted task");
		run(f, deleted, "NEEDS_INPUT", "1 minute");
		execute("DELETE FROM brain.tasks WHERE id = ?", deleted);

		String body = activity(f, f.viewer).andExpect(status().isOk()).andReturn().getResponse().getContentAsString();

		assertThat((List<String>) JsonPath.read(body, "$[*].runId")).containsExactly(waiting.toString(),
				running.toString(), queued.toString());
		assertThat((List<String>) JsonPath.read(body, "$[*].taskTitle")).containsExactly("Waiting task",
				"Running task", "Queued task");
		assertThat((List<String>) JsonPath.read(body, "$[*].status")).containsExactly("NEEDS_INPUT", "RUNNING",
				"QUEUED");
	}

	@Test
	void showsWhoIsWorkingOnWhatAndTheLatestStepButNoProjectText() throws Exception {
		Fixture f = fixture();
		UUID task = task(f, "IN_PROGRESS", "Book a table");
		UUID run = run(f, task, "RUNNING", "1 minute");
		execute("UPDATE brain.ai_runs SET reason = 'SECRET-REASON', input_tokens = 100, output_tokens = 50, "
				+ "cost_usd = 0.25 WHERE id = ?", run);
		step(f, run, 1, "MODEL", null);
		step(f, run, 2, "TOOL", "search_knowledge");

		String body = activity(f, f.viewer)
			.andExpect(jsonPath("$[0].agentId").value(f.agent.toString()))
			.andExpect(jsonPath("$[0].agentName").value("Backend agent"))
			.andExpect(jsonPath("$[0].taskId").value(task.toString()))
			.andExpect(jsonPath("$[0].projectId").value(f.project.toString()))
			.andExpect(jsonPath("$[0].projectName").value("Project " + f.project))
			.andExpect(jsonPath("$[0].currentStep.step").value(2))
			.andExpect(jsonPath("$[0].currentStep.kind").value("TOOL"))
			.andExpect(jsonPath("$[0].currentStep.toolName").value("search_knowledge"))
			.andExpect(jsonPath("$[0].maxSteps").value(20))
			.andExpect(jsonPath("$[0].costUsd").value(0.25))
			.andExpect(jsonPath("$[0].inputTokens").value(100))
			.andExpect(jsonPath("$[0].outputTokens").value(50))
			.andExpect(jsonPath("$[0].createdAt").isNotEmpty())
			.andReturn().getResponse().getContentAsString();

		assertThat(body).doesNotContain("SECRET", "reason", "argument", "goal");
	}

	@Test
	void aCodingRunShowsItsLatestStepSummaryAndPullRequest() throws Exception {
		Fixture f = fixture();
		UUID task = task(f, "IN_PROGRESS", "Add login");
		UUID run = run(f, task, "RUNNING", "1 minute");
		execute("INSERT INTO brain.agent_run_steps (id, organization_id, ai_run_id, step, kind, summary, link, outcome) "
				+ "VALUES (?, ?, ?, 1, 'FILE_WRITE', 'wrote src/Login.java', null, 'OK')", UUID.randomUUID(), f.org, run);
		execute("INSERT INTO brain.task_pull_requests (id, organization_id, project_id, task_id, repository_id, branch, "
				+ "number, url, state, head_sha) VALUES (?, ?, ?, ?, ?, 'pb/x', 5, 'https://github.com/acme/shop/pull/5', "
				+ "'OPEN', 'abc1234')", UUID.randomUUID(), f.org, f.project, task, UUID.randomUUID());

		activity(f, f.viewer).andExpect(jsonPath("$[0].currentStep.summary").value("wrote src/Login.java"))
			.andExpect(jsonPath("$[0].pullRequestUrl").value("https://github.com/acme/shop/pull/5"));
	}

	@Test
	void aRunWithoutStepsHasNoCurrentStep() throws Exception {
		Fixture f = fixture();
		run(f, task(f, "IN_PROGRESS", "Task"), "QUEUED", "1 minute");

		activity(f, f.owner).andExpect(jsonPath("$[0].currentStep").isEmpty())
			.andExpect(jsonPath("$[0].startedAt").isEmpty());
	}

	@Test
	void anotherOrganizationSeesNothing() throws Exception {
		Fixture f = fixture();
		Fixture other = fixture();
		run(f, task(f, "IN_PROGRESS", "Task"), "RUNNING", "1 minute");

		activity(other, other.owner).andExpect(jsonPath("$.length()").value(0));
		activity(f, other.owner).andExpect(status().isNotFound());
	}

	private record Fixture(UUID owner, UUID org, UUID viewer, UUID project, UUID role, UUID agent, UUID version) {
	}

	private static Fixture fixture() throws Exception {
		UUID owner = seedProfile();
		UUID org = seedOrg(owner);
		UUID project = seedProject(org, owner, "ACTIVE");
		UUID role = seedJobRole(org, "Backend", true);
		UUID agent = UUID.randomUUID();
		UUID version = UUID.randomUUID();
		execute("""
				INSERT INTO brain.agent_definitions (id, organization_id, key, name, approver_job_role_id, created_by)
				VALUES (?, ?, 'BACKEND', 'Backend agent', ?, ?)
				""", agent, org, role, owner);
		execute("""
				INSERT INTO brain.agent_definition_versions (id, organization_id, agent_id, version, role_prompt,
				    allowed_tools, provider, model, output_kind, created_by)
				VALUES (?, ?, ?, 1, 'Prompt', ARRAY['list_tasks'], 'groq', 'm', 'DRAFT_CODE', ?)
				""", version, org, agent, owner);
		return new Fixture(owner, org, seedMember(org, "VIEWER"), project, role, agent, version);
	}

	private static UUID task(Fixture f, String taskStatus, String title) throws Exception {
		UUID task = UUID.randomUUID();
		execute("""
				INSERT INTO brain.tasks (id, organization_id, project_id, title, status, created_by, responsible_job_role_id)
				VALUES (?, ?, ?, ?, ?, ?, ?)
				""", task, f.org, f.project, title, taskStatus, f.owner, f.role);
		return task;
	}

	private static UUID run(Fixture f, UUID task, String runStatus, String ago) throws Exception {
		UUID run = UUID.randomUUID();
		execute("INSERT INTO brain.ai_runs (id, organization_id, project_id, run_type, status, task_id, "
				+ "agent_version_id, contract_version, previous_task_status, requested_by, created_at) "
				+ "VALUES (?, ?, ?, 'AGENT', ?, ?, ?, 1, 'TODO', ?, now() - interval '" + ago + "')", run, f.org,
				f.project, runStatus, task, f.version, f.owner);
		return run;
	}

	private static void step(Fixture f, UUID run, int number, String kind, String tool) throws Exception {
		execute("INSERT INTO brain.agent_run_steps (id, organization_id, ai_run_id, step, kind, tool_name, "
				+ "argument_summary, outcome) VALUES (?, ?, ?, ?, ?, ?, 'SECRET-ARGUMENT', 'OK')", UUID.randomUUID(),
				f.org, run, number, kind, tool);
	}

	private ResultActions activity(Fixture f, UUID user) throws Exception {
		return mvc.perform(get(ORGS + "/" + f.org + "/agent-activity").with(as(user)));
	}

}
