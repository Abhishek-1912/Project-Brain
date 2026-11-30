package com.projectbrain;

import static org.assertj.core.api.Assertions.assertThat;
import static org.hamcrest.Matchers.contains;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.get;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.patch;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.post;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.jsonPath;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.status;

import java.util.List;
import java.util.UUID;

import com.jayway.jsonpath.JsonPath;
import com.projectbrain.agent.api.AgentReader;
import com.projectbrain.organization.api.OrgTx;
import com.projectbrain.organization.api.Permission;
import com.projectbrain.support.TeamApiTestBase;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.test.context.SpringBootTest;
import org.springframework.boot.webmvc.test.autoconfigure.AutoConfigureMockMvc;
import org.springframework.http.MediaType;
import org.springframework.test.context.TestPropertySource;
import org.springframework.test.web.servlet.MockMvc;
import org.springframework.test.web.servlet.ResultActions;

@SpringBootTest
@AutoConfigureMockMvc
@TestPropertySource(properties = { "SUPABASE_URL=http://127.0.0.1:1", "APP_CORS_ALLOWED_ORIGINS=http://localhost:5173",
		"AI_PROVIDER=groq" })
class AgentApiTest extends TeamApiTestBase {

	private static final String ALL_TOOLS = "[\"list_projects\",\"search_knowledge\",\"get_architecture\","
			+ "\"list_stories\",\"list_tasks\",\"list_job_roles\",\"list_notes\"]";

	@Autowired
	private MockMvc mvc;

	@Autowired
	private AgentReader reader;

	@Autowired
	private OrgTx orgTx;

	@Test
	void newOrganizationHasSixStandardAgents() throws Exception {
		Fixture f = fixture();

		String body = agents(f, f.owner).andExpect(status().isOk())
			.andExpect(jsonPath("$.length()").value(6))
			.andReturn().getResponse().getContentAsString();

		List<String> keys = JsonPath.read(body, "$[*].key");
		assertThat(keys).containsExactly("PROJECT_MANAGER", "ARCHITECT", "BACKEND", "FRONTEND", "QA", "DEVOPS");
		List<String> outputs = JsonPath.read(body, "$[*].currentVersion.outputKind");
		assertThat(outputs).containsExactly("TASK_BREAKDOWN", "DESIGN_NOTES", "DRAFT_CODE", "DRAFT_CODE", "TEST_CASES",
				"RELEASE_STEPS");
		List<List<String>> kindSets = JsonPath.read(body, "$[*].currentVersion.outputKinds");
		assertThat(kindSets).containsExactly(List.of("TASK_BREAKDOWN"), List.of("DESIGN_NOTES"),
				List.of("DRAFT_CODE", "CODE_CHANGE"), List.of("DRAFT_CODE", "CODE_CHANGE"),
				List.of("TEST_CASES", "CODE_CHANGE"), List.of("RELEASE_STEPS", "CODE_CHANGE"));
		List<String> models = JsonPath.read(body, "$[*].currentVersion.model");
		assertThat(models).containsExactly("openai/gpt-oss-120b", "openai/gpt-oss-120b", "openai/gpt-oss-20b",
				"openai/gpt-oss-20b", "openai/gpt-oss-20b", "openai/gpt-oss-20b");
		List<String> roles = List.of("Project Manager", "Architect", "Backend", "Frontend", "QA", "DevOps");
		for (int i = 0; i < roles.size(); i++) {
			String role = JsonPath.read(body, "$[" + i + "].approverJobRoleId");
			assertThat(countRows("SELECT count(*) FROM brain.job_roles WHERE id = ? AND name = ?",
					UUID.fromString(role), roles.get(i))).isEqualTo(1);
		}
		agents(f, f.owner).andExpect(jsonPath("$[2].isStandard").value(true))
			.andExpect(jsonPath("$[2].active").value(true))
			.andExpect(jsonPath("$[2].currentVersion.version").value(1))
			.andExpect(jsonPath("$[2].currentVersion.provider").value("groq"))
			.andExpect(jsonPath("$[2].currentVersion.rolePrompt",
					org.hamcrest.Matchers.containsString("Backend agent")))
			.andExpect(jsonPath("$[2].currentVersion.playbook", org.hamcrest.Matchers.containsString("1.")))
			.andExpect(jsonPath("$[2].currentVersion.allowedTools.length()").value(7))
			.andExpect(jsonPath("$[2].currentVersion.maxTokensPerRun").value(60000))
			.andExpect(jsonPath("$[2].currentVersion.maxCostUsdPerRun").value(0.5))
			.andExpect(jsonPath("$[2].currentVersion.maxSteps").value(20));
	}

	@Test
	void membersAndViewersReadButCannotChangeAgents() throws Exception {
		Fixture f = fixture();
		UUID agent = standardAgent(f, "BACKEND");

		for (UUID user : List.of(f.member, f.viewer)) {
			agents(f, user).andExpect(status().isOk());
			versions(f, user, agent).andExpect(status().isOk());
			create(f, user, custom("CUSTOM_X", f.role, version())).andExpect(status().isForbidden());
			addVersion(f, user, agent, version()).andExpect(status().isForbidden());
			update(f, user, agent, "{\"active\":false}").andExpect(status().isForbidden());
		}
	}

	@Test
	void adminCreatesACustomAgentAndADuplicateKeyConflicts() throws Exception {
		Fixture f = fixture();
		UUID admin = seedMember(f.org, "ADMIN");

		create(f, admin, custom("CUSTOM_DOCS", f.role, version()))
			.andExpect(status().isCreated())
			.andExpect(jsonPath("$.key").value("CUSTOM_DOCS"))
			.andExpect(jsonPath("$.isStandard").value(false))
			.andExpect(jsonPath("$.active").value(true))
			.andExpect(jsonPath("$.approverJobRoleId").value(f.role.toString()))
			.andExpect(jsonPath("$.currentVersion.version").value(1))
			.andExpect(jsonPath("$.currentVersion.outputKind").value("DOCUMENT"));
		create(f, f.owner, custom("CUSTOM_DOCS", f.role, version())).andExpect(status().isConflict());
	}

	@Test
	void unsetLimitsUseTheDefaults() throws Exception {
		Fixture f = fixture();

		create(f, f.owner, custom("CUSTOM_DEFAULTS", f.role, """
				{"rolePrompt":"Write docs.","allowedTools":[],"provider":"groq","model":"openai/gpt-oss-20b",
				 "outputKind":"DOCUMENT"}
				"""))
			.andExpect(status().isCreated())
			.andExpect(jsonPath("$.currentVersion.playbook").value(""))
			.andExpect(jsonPath("$.currentVersion.maxTokensPerRun").value(60000))
			.andExpect(jsonPath("$.currentVersion.maxCostUsdPerRun").value(0.5))
			.andExpect(jsonPath("$.currentVersion.maxSteps").value(20));
	}

	@Test
	void newVersionBecomesCurrentAndOldOnesStayReadable() throws Exception {
		Fixture f = fixture();
		UUID agent = standardAgent(f, "BACKEND");

		addVersion(f, f.owner, agent, version().replace("Write docs.", "Second prompt."))
			.andExpect(status().isCreated())
			.andExpect(jsonPath("$.version").value(2));

		agents(f, f.owner).andExpect(jsonPath("$[2].currentVersion.version").value(2))
			.andExpect(jsonPath("$[2].currentVersion.rolePrompt").value("Second prompt."));
		versions(f, f.viewer, agent).andExpect(jsonPath("$.length()").value(2))
			.andExpect(jsonPath("$[0].version").value(2))
			.andExpect(jsonPath("$[1].version").value(1))
			.andExpect(jsonPath("$[1].rolePrompt", org.hamcrest.Matchers.containsString("Backend agent")));
	}

	@Test
	void invalidSetupsAreRefused() throws Exception {
		Fixture f = fixture();
		UUID agent = standardAgent(f, "BACKEND");
		UUID inactive = seedJobRole(f.org, "Retired", false);
		Fixture other = fixture();

		for (String bad : List.of(
				version().replace("[\"list_tasks\"]", "[\"ask_project\"]"),
				version().replace("[\"list_tasks\"]", "[\"create_task\"]"),
				version().replace("[\"list_tasks\"]", "[\"list_tasks\",\"drop_database\"]"),
				version().replace("openai/gpt-oss-20b", "unlisted-model"),
				version().replace("\"groq\"", "\"gemini\""),
				version().replace("DOCUMENT", "PULL_REQUEST"),
				version().replace("Write docs.", "   "),
				version().replace("\"maxTokensPerRun\":2000", "\"maxTokensPerRun\":999"),
				version().replace("\"maxTokensPerRun\":2000", "\"maxTokensPerRun\":500001"),
				version().replace("\"maxCostUsdPerRun\":1", "\"maxCostUsdPerRun\":10.01"),
				version().replace("\"maxCostUsdPerRun\":1", "\"maxCostUsdPerRun\":-1"),
				version().replace("\"maxSteps\":5", "\"maxSteps\":0"),
				version().replace("\"maxSteps\":5", "\"maxSteps\":51"))) {
			assertThat(bad).isNotEqualTo(version());
			addVersion(f, f.owner, agent, bad).andExpect(status().isUnprocessableContent());
		}
		create(f, f.owner, custom("CUSTOM_A", inactive, version())).andExpect(status().isUnprocessableContent());
		create(f, f.owner, custom("CUSTOM_B", other.role, version())).andExpect(status().isUnprocessableContent());
		create(f, f.owner, custom("BACKEND", f.role, version())).andExpect(status().isUnprocessableContent());
		create(f, f.owner, custom("CUSTOM_lower", f.role, version())).andExpect(status().isUnprocessableContent());
		update(f, f.owner, agent, "{\"approverJobRoleId\":\"" + inactive + "\"}")
			.andExpect(status().isUnprocessableContent());
		update(f, f.owner, agent, "{\"name\":\"  \"}").andExpect(status().isUnprocessableContent());
		versions(f, f.owner, agent).andExpect(jsonPath("$.length()").value(1));
		agents(f, f.owner).andExpect(jsonPath("$.length()").value(6));
	}

	@Test
	void aVersionKeepsASetOfOutputKinds() throws Exception {
		Fixture f = fixture();
		UUID agent = standardAgent(f, "BACKEND");

		addVersion(f, f.owner, agent, version().replace("\"outputKind\":\"DOCUMENT\"",
				"\"outputKind\":\"DOCUMENT\",\"outputKinds\":[\"PLAN\",\"DOCUMENT\",\"PLAN\"]"))
			.andExpect(status().isCreated())
			.andExpect(jsonPath("$.outputKind").value("DOCUMENT"))
			.andExpect(jsonPath("$.outputKinds", contains("PLAN", "DOCUMENT")));
		addVersion(f, f.owner, agent, version())
			.andExpect(status().isCreated())
			.andExpect(jsonPath("$.outputKinds", contains("DOCUMENT")));
		addVersion(f, f.owner, agent, version().replace("\"outputKind\":\"DOCUMENT\"",
				"\"outputKind\":\"DOCUMENT\",\"outputKinds\":[\"PLAN\"]"))
			.andExpect(status().isUnprocessableContent());
		addVersion(f, f.owner, agent, version().replace("\"outputKind\":\"DOCUMENT\"",
				"\"outputKind\":\"DOCUMENT\",\"outputKinds\":[\"DOCUMENT\",\"PULL_REQUEST\"]"))
			.andExpect(status().isUnprocessableContent());
		addVersion(f, f.owner, agent, version().replace("\"outputKind\":\"DOCUMENT\"",
				"\"outputKind\":\"CODE_CHANGE\""))
			.andExpect(status().isCreated())
			.andExpect(jsonPath("$.outputKinds", contains("CODE_CHANGE")));
	}

	@Test
	void deactivatedAgentIsNotOfferedForItsJobRole() throws Exception {
		Fixture f = fixture();
		UUID agent = standardAgent(f, "BACKEND");
		UUID backend = jobRole(f.org, "Backend");
		assertThat(offered(f, backend)).containsExactly(agent);

		update(f, f.owner, agent, "{\"active\":false,\"name\":\"Old backend\",\"description\":\"Retired\"}")
			.andExpect(status().isOk())
			.andExpect(jsonPath("$.active").value(false))
			.andExpect(jsonPath("$.name").value("Old backend"))
			.andExpect(jsonPath("$.description").value("Retired"))
			.andExpect(jsonPath("$.currentVersion.version").value(1));

		assertThat(offered(f, backend)).isEmpty();
	}

	@Test
	void auditsCarryNoPromptText() throws Exception {
		Fixture f = fixture();
		String secret = version().replace("Write docs.", "SECRET-PROMPT").replace("Short.", "SECRET-PLAYBOOK");

		String created = create(f, f.owner, custom("CUSTOM_AUDIT", f.role, secret)).andReturn().getResponse()
			.getContentAsString();
		UUID agent = UUID.fromString(JsonPath.read(created, "$.id"));
		addVersion(f, f.owner, agent, secret).andExpect(status().isCreated());
		update(f, f.owner, agent, "{\"active\":false}").andExpect(status().isOk());

		for (String action : List.of("AGENT_CREATED", "AGENT_VERSION_CREATED", "AGENT_UPDATED")) {
			assertThat(countRows("SELECT count(*) FROM brain.audit_events WHERE organization_id = ? AND action = ?",
					f.org, action)).as(action).isEqualTo(1);
		}
		assertThat(countRows(
				"SELECT count(*) FROM brain.audit_events WHERE organization_id = ? AND metadata::text LIKE '%SECRET%'",
				f.org)).isZero();
	}

	@Test
	void anotherOrganizationGets404() throws Exception {
		Fixture f = fixture();
		Fixture other = fixture();
		UUID agent = standardAgent(f, "BACKEND");

		agents(f, other.owner).andExpect(status().isNotFound());
		versions(other, other.owner, agent).andExpect(status().isNotFound());
		addVersion(other, other.owner, agent, version()).andExpect(status().isNotFound());
		update(other, other.owner, agent, "{\"active\":false}").andExpect(status().isNotFound());
	}

	/** An organization created through the API, so it is set up the way real ones are. */
	private record Fixture(UUID owner, UUID org, UUID member, UUID viewer, UUID role) {
	}

	private Fixture fixture() throws Exception {
		UUID owner = seedProfile();
		String body = mvc.perform(post(ORGS).with(as(owner))
			.contentType(MediaType.APPLICATION_JSON)
			.content("{\"name\":\"Agents\",\"slug\":\"agents-" + UUID.randomUUID() + "\"}"))
			.andExpect(status().isCreated())
			.andReturn().getResponse().getContentAsString();
		UUID org = UUID.fromString(JsonPath.read(body, "$.id"));
		return new Fixture(owner, org, seedMember(org, "MEMBER"), seedMember(org, "VIEWER"),
				seedJobRole(org, "Writer", true));
	}

	private static String version() {
		return """
				{"rolePrompt":"Write docs.","playbook":"Short.","allowedTools":["list_tasks"],"provider":"groq",
				 "model":"openai/gpt-oss-20b","maxTokensPerRun":2000,"maxCostUsdPerRun":1,"maxSteps":5,
				 "outputKind":"DOCUMENT"}
				""";
	}

	private static String custom(String key, UUID role, String version) {
		return "{\"key\":\"%s\",\"name\":\"Docs agent\",\"description\":\"Writes docs\",\"approverJobRoleId\":\"%s\",\"version\":%s}"
			.formatted(key, role, version);
	}

	private ResultActions agents(Fixture f, UUID user) throws Exception {
		return mvc.perform(get(ORGS + "/" + f.org + "/agents").with(as(user)));
	}

	private ResultActions versions(Fixture f, UUID user, UUID agent) throws Exception {
		return mvc.perform(get(ORGS + "/" + f.org + "/agents/" + agent + "/versions").with(as(user)));
	}

	private ResultActions create(Fixture f, UUID user, String body) throws Exception {
		return mvc.perform(post(ORGS + "/" + f.org + "/agents").with(as(user))
			.contentType(MediaType.APPLICATION_JSON)
			.content(body));
	}

	private ResultActions addVersion(Fixture f, UUID user, UUID agent, String body) throws Exception {
		return mvc.perform(post(ORGS + "/" + f.org + "/agents/" + agent + "/versions").with(as(user))
			.contentType(MediaType.APPLICATION_JSON)
			.content(body));
	}

	private ResultActions update(Fixture f, UUID user, UUID agent, String body) throws Exception {
		return mvc.perform(patch(ORGS + "/" + f.org + "/agents/" + agent).with(as(user))
			.contentType(MediaType.APPLICATION_JSON)
			.content(body));
	}

	private List<UUID> offered(Fixture f, UUID jobRole) {
		return orgTx.inOrgAs(f.owner, f.org, Permission.VIEW,
				() -> reader.activeForJobRole(f.org, jobRole).stream().map(agent -> agent.id()).toList());
	}

	private UUID standardAgent(Fixture f, String key) throws Exception {
		String body = agents(f, f.owner).andReturn().getResponse().getContentAsString();
		List<String> ids = JsonPath.read(body, "$[?(@.key == '" + key + "')].id");
		return UUID.fromString(ids.get(0));
	}

	private static UUID jobRole(UUID org, String name) throws Exception {
		try (var connection = adminConnection();
				var statement = connection
					.prepareStatement("SELECT id FROM brain.job_roles WHERE organization_id = ? AND name = ?")) {
			statement.setObject(1, org);
			statement.setString(2, name);
			try (var result = statement.executeQuery()) {
				result.next();
				return result.getObject(1, UUID.class);
			}
		}
	}

}
