package com.projectbrain;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.get;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.post;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.jsonPath;

import java.net.URI;
import java.net.http.HttpClient;
import java.net.http.HttpRequest;
import java.net.http.HttpResponse;
import java.time.Instant;
import java.time.temporal.ChronoUnit;
import java.util.List;
import java.util.Map;
import java.util.Set;
import java.util.UUID;

import com.jayway.jsonpath.JsonPath;
import com.projectbrain.identity.api.RunTokenIssuer;
import com.projectbrain.organization.api.OrgTx;
import com.projectbrain.support.McpTestClient;
import com.projectbrain.support.TeamApiTestBase;
import io.modelcontextprotocol.spec.McpSchema;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.test.context.SpringBootTest;
import org.springframework.boot.test.web.server.LocalServerPort;
import org.springframework.boot.webmvc.test.autoconfigure.AutoConfigureMockMvc;
import org.springframework.http.MediaType;
import org.springframework.test.context.TestPropertySource;
import org.springframework.test.web.servlet.MockMvc;
import org.springframework.test.web.servlet.result.MockMvcResultMatchers;

@SpringBootTest(webEnvironment = SpringBootTest.WebEnvironment.RANDOM_PORT)
@AutoConfigureMockMvc
@TestPropertySource(properties = { "SUPABASE_URL=http://127.0.0.1:1", "APP_CORS_ALLOWED_ORIGINS=http://localhost:5173" })
class RunTokenTest extends TeamApiTestBase {

	private static final String NOT_ALLOWED = "This agent is not allowed to use that tool.";

	@LocalServerPort
	private int port;

	@Autowired
	private RunTokenIssuer issuer;

	@Autowired
	private OrgTx orgTx;

	@Autowired
	private MockMvc mvc;

	@Test
	void runTokenCallsItsAllowedTools() throws Exception {
		Fixture f = fixture("ADMIN");

		try (McpTestClient mcp = McpTestClient.connect(port, f.token)) {
			McpSchema.CallToolResult tasks = mcp.call("list_tasks", project(f));
			assertThat(tasks.isError()).isFalse();
			assertThat(text(tasks)).contains("Set up the database");
			assertThat(text(mcp.call("list_projects", Map.of()))).contains(f.project.toString());
		}
	}

	@Test
	void otherToolsAreRefusedAndRecorded() throws Exception {
		Fixture f = fixture("ADMIN");
		Map<String, Object> write = Map.of("projectId", f.project.toString(), "title", "Injected", "jobRole", "Backend",
				"body", "Injected", "question", "Anything?");

		try (McpTestClient mcp = McpTestClient.connect(port, f.token)) {
			for (String tool : List.of("list_notes", "ask_project", "create_task", "add_note")) {
				McpSchema.CallToolResult result = mcp.call(tool, write);
				assertThat(result.isError()).as(tool).isTrue();
				assertThat(text(result)).as(tool).isEqualTo(NOT_ALLOWED);
			}
		}

		assertThat(countRows("SELECT count(*) FROM brain.tasks WHERE organization_id = ?", f.org)).isEqualTo(1);
		assertThat(countRows("SELECT count(*) FROM brain.knowledge_notes WHERE organization_id = ?", f.org)).isZero();
		assertThat(countRows("SELECT count(*) FROM brain.knowledge_answers WHERE organization_id = ?", f.org)).isZero();
		assertThat(countRows("""
				SELECT count(*) FROM brain.audit_events
				WHERE organization_id = ? AND actor_id = ? AND action = 'AGENT_TOOL_DENIED' AND entity_id = ?
				  AND metadata->>'via' = 'AGENT' AND metadata->>'runId' = ? AND metadata->>'tool' = 'create_task'
				  AND metadata->>'outcome' = 'DENIED' AND metadata->>'tokenId' IS NULL
				""", f.org, f.user, f.run, f.run.toString())).isEqualTo(1);
	}

	@Test
	void toolListShowsOnlyAllowedTools() throws Exception {
		Fixture f = fixture("ADMIN");

		try (McpTestClient mcp = McpTestClient.connect(port, f.token)) {
			assertThat(mcp.client().listTools().tools()).extracting(McpSchema.Tool::name)
				.containsExactlyInAnyOrder("list_tasks", "list_projects");
		}
		String personal = McpTestClient.seedToken(f.user, f.org, "READ");
		try (McpTestClient mcp = McpTestClient.connect(port, personal)) {
			assertThat(mcp.client().listTools().tools()).hasSizeGreaterThanOrEqualTo(10);
		}
	}

	@Test
	void resourcesAreRefused() throws Exception {
		Fixture f = fixture("ADMIN");

		try (McpTestClient mcp = McpTestClient.connect(port, f.token)) {
			for (String kind : List.of("stories", "architecture")) {
				assertThatThrownBy(() -> mcp.client()
					.readResource(new McpSchema.ReadResourceRequest(
							"projectbrain://projects/" + f.project + "/" + kind)))
					.hasMessageContaining("not allowed");
			}
		}
	}

	@Test
	void anotherOrganizationsProjectIsNotFound() throws Exception {
		Fixture f = fixture("ADMIN");
		Fixture other = fixture("ADMIN");

		try (McpTestClient mcp = McpTestClient.connect(port, f.token)) {
			McpSchema.CallToolResult result = mcp.call("list_tasks", project(other));
			assertThat(result.isError()).isTrue();
			assertThat(text(result)).containsIgnoringCase("not found").doesNotContain("Set up the database");
		}
	}

	@Test
	void revokingTheRunsTokenStopsIt() throws Exception {
		Fixture f = fixture("ADMIN");
		assertThat(mcpStatus(f.token)).isEqualTo(200);

		orgTx.forMaintenance(f.user, f.org, () -> {
			issuer.revokeForRun(f.org, f.run);
			return null;
		});

		assertThat(mcpStatus(f.token)).isEqualTo(401);
	}

	@Test
	void anExpiredTokenIsRefused() throws Exception {
		Fixture f = fixture("ADMIN");

		execute("UPDATE brain.access_tokens SET created_at = now() - interval '2 minutes', "
				+ "expires_at = now() - interval '1 minute' WHERE ai_run_id = ?", f.run);

		assertThat(mcpStatus(f.token)).isEqualTo(401);
	}

	@Test
	void theTokenDiesWithItsRun() throws Exception {
		Fixture f = fixture("ADMIN");

		execute("UPDATE brain.ai_runs SET status = 'SUCCEEDED' WHERE id = ?", f.run);

		assertThat(mcpStatus(f.token)).isEqualTo(401);
	}

	@Test
	void removingThePersonStopsTheRun() throws Exception {
		Fixture f = fixture("ADMIN");

		try (McpTestClient mcp = McpTestClient.connect(port, f.token)) {
			assertThat(mcp.call("list_tasks", project(f)).isError()).isFalse();
			execute("DELETE FROM brain.organization_members WHERE organization_id = ? AND user_id = ?", f.org, f.user);

			assertThatThrownBy(() -> mcp.call("list_tasks", project(f))).hasMessageContaining("Authorization");
		}
	}

	@Test
	void aRunTokenIsRefusedByTheApi() throws Exception {
		Fixture f = fixture("ADMIN");
		HttpRequest request = HttpRequest
			.newBuilder(URI.create("http://localhost:" + port + ORGS + "/" + f.org + "/projects"))
			.header("Authorization", "Bearer " + f.token)
			.build();

		assertThat(HttpClient.newHttpClient().send(request, HttpResponse.BodyHandlers.discarding()).statusCode())
			.isEqualTo(401);
	}

	@Test
	void runTokensAreNotPersonalTokens() throws Exception {
		Fixture f = fixture("ADMIN");
		for (int i = 0; i < 9; i++) {
			McpTestClient.seedToken(f.user, f.org, "READ");
		}
		String tokens = ORGS + "/" + f.org + "/access-tokens";

		// Nine personal tokens and one run token: a tenth personal token is still allowed.
		mvc.perform(post(tokens).with(as(f.user))
			.contentType(MediaType.APPLICATION_JSON)
			.content("{\"name\":\"Tenth\",\"scope\":\"READ\",\"expiresInDays\":7}"))
			.andExpect(MockMvcResultMatchers.status().isCreated());
		String listing = mvc.perform(get(tokens).with(as(f.user)))
			.andExpect(jsonPath("$.items.length()").value(10))
			.andReturn().getResponse().getContentAsString();
		assertThat((List<String>) JsonPath.read(listing, "$.items[*].name")).doesNotContain("Agent run");
		UUID runToken = id("SELECT id FROM brain.access_tokens WHERE ai_run_id = ?", f.run);
		mvc.perform(post(tokens + "/" + runToken + "/revoke").with(as(f.user))).andExpect(MockMvcResultMatchers.status().isNotFound());
		assertThat(mcpStatus(f.token)).isEqualTo(200);
	}

	@Test
	void onlyTheHashIsStored() throws Exception {
		Fixture f = fixture("MEMBER");

		assertThat(countRows("""
				SELECT count(*) FROM brain.access_tokens
				WHERE ai_run_id = ? AND kind = 'AGENT_RUN' AND scope = 'READ' AND user_id = ? AND token_hash <> ?
				  AND display_prefix = ? AND allowed_tools = ARRAY['list_projects', 'list_tasks']
				""", f.run, f.user, f.token, f.token.substring(0, 8))).isEqualTo(1);
		assertThat(countRows("SELECT count(*) FROM brain.audit_events WHERE metadata::text LIKE ?",
				"%" + f.token.substring(3) + "%")).isZero();
	}

	private record Fixture(UUID user, UUID org, UUID project, UUID run, String token) {
	}

	/** A running agent run, started by a member with the given access role, and its token. */
	private Fixture fixture(String role) throws Exception {
		UUID owner = seedProfile();
		UUID org = seedOrg(owner);
		UUID user = seedMember(org, role);
		UUID project = seedProject(org, owner, "ACTIVE");
		UUID jobRole = seedJobRole(org, "Backend", true);
		UUID task = UUID.randomUUID();
		execute("""
				INSERT INTO brain.tasks (id, organization_id, project_id, title, status, created_by, responsible_job_role_id)
				VALUES (?, ?, ?, 'Set up the database', 'TODO', ?, ?)
				""", task, org, project, owner, jobRole);
		UUID agent = UUID.randomUUID();
		UUID version = UUID.randomUUID();
		execute("""
				INSERT INTO brain.agent_definitions (id, organization_id, key, name, approver_job_role_id, created_by)
				VALUES (?, ?, 'BACKEND', 'Backend agent', ?, ?)
				""", agent, org, jobRole, owner);
		execute("""
				INSERT INTO brain.agent_definition_versions (id, organization_id, agent_id, version, role_prompt,
				    allowed_tools, provider, model, output_kind, created_by)
				VALUES (?, ?, ?, 1, 'Prompt', ARRAY['list_tasks'], 'groq', 'm', 'DRAFT_CODE', ?)
				""", version, org, agent, owner);
		UUID run = UUID.randomUUID();
		execute("""
				INSERT INTO brain.ai_runs (id, organization_id, project_id, run_type, status, task_id, agent_version_id,
				    contract_version, previous_task_status, requested_by)
				VALUES (?, ?, ?, 'AGENT', 'RUNNING', ?, ?, 1, 'TODO', ?)
				""", run, org, project, task, version, user);
		String token = orgTx.forMaintenance(user, org, () -> issuer.issue(org, user, run,
				Set.of("list_tasks", "list_projects"), Instant.now().plus(16, ChronoUnit.MINUTES)));
		return new Fixture(user, org, project, run, token);
	}

	private static UUID id(String sql, UUID param) throws Exception {
		try (var connection = adminConnection(); var statement = connection.prepareStatement(sql)) {
			statement.setObject(1, param);
			try (var result = statement.executeQuery()) {
				result.next();
				return result.getObject(1, UUID.class);
			}
		}
	}

	private int mcpStatus(String token) throws Exception {
		return McpTestClient.rawStatus(port, "Bearer " + token, "/mcp");
	}

	private static Map<String, Object> project(Fixture f) {
		return Map.of("projectId", f.project.toString());
	}

	private static String text(McpSchema.CallToolResult result) {
		return ((McpSchema.TextContent) result.content().get(0)).text();
	}

}
