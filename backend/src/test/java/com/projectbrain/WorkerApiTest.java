package com.projectbrain;

import static com.projectbrain.support.GitHubTestSupport.GITHUB;
import static org.assertj.core.api.Assertions.assertThat;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.post;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.jsonPath;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.status;

import java.nio.charset.StandardCharsets;
import java.security.MessageDigest;
import java.util.UUID;

import com.jayway.jsonpath.JsonPath;
import com.projectbrain.support.GitHubTestSupport;
import com.projectbrain.support.McpTestClient;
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
		"projectbrain.ai.models[0].provider=groq", "projectbrain.ai.models[0].model=cheap",
		"projectbrain.ai.models[0].display-name=Cheap", "projectbrain.ai.models[0].billing-tier=FREE",
		"projectbrain.ai.models[0].input-usd-per-million=0", "projectbrain.ai.models[0].output-usd-per-million=0",
		"projectbrain.ai.models[0].tier=CHEAP" })
class WorkerApiTest extends TeamApiTestBase {

	private static final String CLAIM = "/api/v1/worker/claim";

	private static final java.util.concurrent.atomic.AtomicLong REPO_IDS = new java.util.concurrent.atomic.AtomicLong();

	private final JsonMapper json = JsonMapper.builder().build();

	@Autowired
	private MockMvc mvc;

	@DynamicPropertySource
	static void github(DynamicPropertyRegistry registry) {
		GitHubTestSupport.register(registry);
	}

	@BeforeEach
	void resetGitHub() {
		GITHUB.clear();
		GitHubTestSupport.privateRepository("acme", "shop", 42);
	}

	@Test
	void aClaimHandsOverTheRunAndStartsIt() throws Exception {
		Run run = codingRun();

		claim(run.id, run.ticket).andExpect(status().isOk())
			.andExpect(jsonPath("$.githubToken").value("ghs_test"))
			.andExpect(jsonPath("$.repo.owner").value("acme"))
			.andExpect(jsonPath("$.repo.name").value("shop"))
			.andExpect(jsonPath("$.repo.cloneUrl").value("https://github.com/acme/shop.git"))
			.andExpect(jsonPath("$.branch").value("pb/abc-login"))
			.andExpect(jsonPath("$.contract.goal").value("Add login"))
			.andExpect(jsonPath("$.contract.acceptanceCriteria[0]").value("Works"))
			.andExpect(jsonPath("$.rolePrompt").value("Write code."))
			.andExpect(jsonPath("$.playbook").value("Small steps."))
			.andExpect(jsonPath("$.rejectionComments.length()").value(0))
			.andExpect(jsonPath("$.caps.timeSeconds").value(1200))
			.andExpect(jsonPath("$.caps.maxSteps").value(20))
			.andExpect(jsonPath("$.caps.commandSeconds").value(300))
			.andExpect(jsonPath("$.allowedTools[0]").value("list_tasks"))
			.andExpect(jsonPath("$.provider").value("groq"))
			.andExpect(jsonPath("$.model").value("cheap"))
			.andExpect(jsonPath("$.runToken").isNotEmpty());

		assertThat(countRows("SELECT count(*) FROM brain.ai_runs WHERE id = ? AND status = 'RUNNING' "
				+ "AND last_heartbeat_at IS NOT NULL", run.id)).isEqualTo(1);
		JsonNode tokenRequest = json.readTree(GITHUB.requests("POST", "/app/installations/7/access_tokens").get(0).body());
		assertThat(tokenRequest.get("repository_ids").get(0).asLong()).isEqualTo(run.repoId);
		assertThat(tokenRequest.get("repository_ids").size()).isEqualTo(1);
		assertThat(tokenRequest.get("permissions").get("contents").asString()).isEqualTo("write");
		assertThat(tokenRequest.get("permissions").size()).isEqualTo(1);
	}

	@Test
	void aTicketWorksOnce() throws Exception {
		Run run = codingRun();

		claim(run.id, run.ticket).andExpect(status().isOk());
		claim(run.id, run.ticket).andExpect(status().isUnauthorized());
	}

	@Test
	void wrongExpiredOrMismatchedTicketsAreRefused() throws Exception {
		Run run = codingRun();
		Run other = codingRun();

		claim(run.id, "not-the-ticket").andExpect(status().isUnauthorized());
		claim(other.id, run.ticket).andExpect(status().isUnauthorized());
		execute("UPDATE brain.worker_tickets SET expires_at = now() - interval '1 second' WHERE ai_run_id = ?", run.id);
		claim(run.id, run.ticket).andExpect(status().isUnauthorized());
		assertThat(countRows("SELECT count(*) FROM brain.ai_runs WHERE id = ? AND status = 'QUEUED'", run.id))
			.isEqualTo(1);
	}

	@Test
	void stepsAreSavedWithTheirSummaryAndLink() throws Exception {
		Run run = codingRun();
		String token = runToken(run);

		step(run.id, token, 1, "FILE_WRITE", "wrote src/a.ts", "https://github.com/acme/shop/commit/abc")
			.andExpect(status().isNoContent());
		step(run.id, token, 2, "COMMAND", "ran tests: 3 passed, 0 failed", null).andExpect(status().isNoContent());

		assertThat(countRows("SELECT count(*) FROM brain.agent_run_steps WHERE ai_run_id = ? AND step = 1 "
				+ "AND kind = 'FILE_WRITE' AND summary = 'wrote src/a.ts' "
				+ "AND link = 'https://github.com/acme/shop/commit/abc'", run.id)).isEqualTo(1);
		assertThat(countRows("SELECT count(*) FROM brain.ai_runs WHERE id = ? AND steps_used = 2", run.id)).isEqualTo(1);
	}

	@Test
	void aLinkOutsideGitHubIsRefused() throws Exception {
		Run run = codingRun();
		String token = runToken(run);

		step(run.id, token, 1, "COMMIT", "committed abc", "https://evil.example/abc")
			.andExpect(status().isUnprocessableEntity());
	}

	@Test
	void heartbeatsAreRecorded() throws Exception {
		Run run = codingRun();
		String token = runToken(run);
		execute("UPDATE brain.ai_runs SET last_heartbeat_at = now() - interval '1 minute' WHERE id = ?", run.id);

		mvc.perform(post(runUrl(run.id) + "/heartbeat").header("Authorization", "Bearer " + token))
			.andExpect(status().isNoContent());

		assertThat(countRows("SELECT count(*) FROM brain.ai_runs WHERE id = ? "
				+ "AND last_heartbeat_at > now() - interval '10 seconds'", run.id)).isEqualTo(1);
	}

	@Test
	void onlyTheRunsOwnTokenIsAccepted() throws Exception {
		Run run = codingRun();
		Run other = codingRun();
		runToken(run);
		String otherToken = runToken(other);
		String personal = McpTestClient.seedToken(run.owner, run.org, "READ");

		step(run.id, otherToken, 1, "COMMIT", "committed abc", null).andExpect(status().isUnauthorized());
		step(run.id, personal, 1, "COMMIT", "committed abc", null).andExpect(status().isUnauthorized());
		step(run.id, null, 1, "COMMIT", "committed abc", null).andExpect(status().isUnauthorized());
	}

	@Test
	void anEndedRunRefusesItsWorker() throws Exception {
		Run run = codingRun();
		String token = runToken(run);
		execute("UPDATE brain.ai_runs SET status = 'FAILED' WHERE id = ?", run.id);

		step(run.id, token, 1, "COMMIT", "committed abc", null).andExpect(status().isUnauthorized());
		mvc.perform(post(runUrl(run.id) + "/heartbeat").header("Authorization", "Bearer " + token))
			.andExpect(status().isUnauthorized());
	}

	@Test
	void aStepPastTheCapEndsTheRun() throws Exception {
		Run run = codingRun();
		String token = runToken(run);

		step(run.id, token, 21, "COMMIT", "committed abc", null).andExpect(status().isConflict());

		assertThat(countRows("SELECT count(*) FROM brain.ai_runs WHERE id = ? AND status = 'LIMIT_REACHED'", run.id))
			.isEqualTo(1);
		assertThat(countRows("SELECT count(*) FROM brain.tasks WHERE id = ? AND status = 'TODO'", run.task)).isEqualTo(1);
		assertThat(countRows("SELECT count(*) FROM brain.access_tokens WHERE ai_run_id = ? AND revoked_at IS NULL",
				run.id)).isZero();
	}

	@Test
	void secretsNeverReachTheAuditLog() throws Exception {
		Run run = codingRun();
		String token = runToken(run);

		assertThat(countRows("SELECT count(*) FROM brain.audit_events WHERE organization_id = ? "
				+ "AND (metadata::text LIKE ? OR metadata::text LIKE ? OR metadata::text LIKE '%ghs_%')", run.org,
				"%" + run.ticket + "%", "%" + token + "%")).isZero();
	}

	private record Run(UUID id, UUID org, UUID owner, UUID task, String ticket, long repoId) {
	}

	/** A queued coding run on a linked repository with an open pull request and a fresh ticket. */
	private static Run codingRun() throws Exception {
		UUID owner = seedProfile();
		UUID org = seedOrg(owner);
		execute("INSERT INTO brain.organization_budgets (organization_id) VALUES (?)", org);
		UUID role = seedJobRole(org, "Backend", true);
		UUID project = seedProject(org, owner, "ACTIVE");
		UUID task = UUID.randomUUID();
		execute("INSERT INTO brain.tasks (id, organization_id, project_id, title, status, created_by, "
				+ "responsible_job_role_id) VALUES (?, ?, ?, 'Add login', 'IN_PROGRESS', ?, ?)", task, org, project, owner,
				role);
		execute("INSERT INTO brain.task_contracts (id, organization_id, project_id, task_id, version, goal, "
				+ "acceptance_criteria, output_kind, checks, created_by) VALUES (?, ?, ?, ?, 1, 'Add login', "
				+ "'[\"Works\"]'::jsonb, 'CODE_CHANGE', ARRAY[]::text[], ?)", UUID.randomUUID(), org, project, task, owner);
		UUID agent = UUID.randomUUID();
		UUID version = UUID.randomUUID();
		execute("INSERT INTO brain.agent_definitions (id, organization_id, key, name, approver_job_role_id, created_by) "
				+ "VALUES (?, ?, 'CUSTOM_CODER', 'Coder', ?, ?)", agent, org, role, owner);
		execute("INSERT INTO brain.agent_definition_versions (id, organization_id, agent_id, version, role_prompt, "
				+ "playbook, allowed_tools, provider, model, max_steps, output_kind, created_by) VALUES (?, ?, ?, 1, "
				+ "'Write code.', 'Small steps.', ARRAY['list_tasks'], 'groq', 'cheap', 20, 'CODE_CHANGE', ?)", version,
				org, agent, owner);
		UUID run = UUID.randomUUID();
		execute("INSERT INTO brain.ai_runs (id, organization_id, project_id, run_type, status, task_id, agent_version_id, "
				+ "contract_version, previous_task_status, requested_by, provider, model) VALUES (?, ?, ?, 'AGENT', 'QUEUED', "
				+ "?, ?, 1, 'TODO', ?, 'groq', 'cheap')", run, org, project, task, version, owner);
		UUID repo = UUID.randomUUID();
		// A fresh repository id per run, so installation tokens cached by earlier tests are not reused.
		long repoId = 1000 + REPO_IDS.incrementAndGet();
		execute("INSERT INTO brain.project_repositories (id, organization_id, project_id, github_owner, github_repo, "
				+ "github_repo_id, installation_id, default_branch, linked_by) VALUES (?, ?, ?, 'acme', 'shop', ?, 7, "
				+ "'main', ?)", repo, org, project, repoId, owner);
		execute("INSERT INTO brain.task_pull_requests (id, organization_id, project_id, task_id, repository_id, branch, "
				+ "number, url, state, head_sha) VALUES (?, ?, ?, ?, ?, 'pb/abc-login', 5, "
				+ "'https://github.com/acme/shop/pull/5', 'OPEN', 'start1')", UUID.randomUUID(), org, project, task, repo);
		String ticket = "ticket-" + UUID.randomUUID();
		execute("INSERT INTO brain.worker_tickets (id, organization_id, ai_run_id, ticket_hash, expires_at) "
				+ "VALUES (?, ?, ?, ?, now() + interval '2 minutes')", UUID.randomUUID(), org, run,
				MessageDigest.getInstance("SHA-256").digest(ticket.getBytes(StandardCharsets.UTF_8)));
		return new Run(run, org, owner, task, ticket, repoId);
	}

	private String runToken(Run run) throws Exception {
		String body = claim(run.id, run.ticket).andExpect(status().isOk()).andReturn().getResponse().getContentAsString();
		return JsonPath.read(body, "$.runToken");
	}

	private ResultActions claim(UUID run, String ticket) throws Exception {
		return mvc.perform(post(CLAIM).contentType(MediaType.APPLICATION_JSON)
			.content("{\"runId\":\"" + run + "\",\"ticket\":\"" + ticket + "\"}"));
	}

	private ResultActions step(UUID run, String token, int number, String kind, String summary, String link)
			throws Exception {
		String body = "{\"step\":" + number + ",\"kind\":\"" + kind + "\",\"summary\":\"" + summary + "\""
				+ (link == null ? "" : ",\"link\":\"" + link + "\"")
				+ ",\"inputTokens\":0,\"outputTokens\":0,\"durationMs\":12,\"outcome\":\"OK\"}";
		var request = post(runUrl(run) + "/steps").contentType(MediaType.APPLICATION_JSON).content(body);
		if (token != null) {
			request.header("Authorization", "Bearer " + token);
		}
		return mvc.perform(request);
	}

	private static String runUrl(UUID run) {
		return "/api/v1/worker/runs/" + run;
	}

}
