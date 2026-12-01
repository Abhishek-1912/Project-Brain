package com.projectbrain.delivery;

import static org.assertj.core.api.Assertions.assertThat;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.delete;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.get;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.post;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.put;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.jsonPath;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.status;

import java.nio.charset.StandardCharsets;
import java.util.Base64;
import java.util.UUID;

import com.projectbrain.delivery.api.PullRequestOpenedEvent;
import com.projectbrain.delivery.api.TaskDeliveredEvent;
import com.projectbrain.support.TeamApiTestBase;
import org.junit.jupiter.api.AfterAll;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.test.context.SpringBootTest;
import org.springframework.boot.webmvc.test.autoconfigure.AutoConfigureMockMvc;
import org.springframework.context.ApplicationEventPublisher;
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
		"projectbrain.worker.watchdog-enabled=false", "projectbrain.github.watch-enabled=false" })
class JiraApiTest extends TeamApiTestBase {

	private static final FakeGitHub JIRA = new FakeGitHub();

	private static final String SITE = "https://acme.atlassian.net";

	private final JsonMapper json = JsonMapper.builder().build();

	@Autowired
	private MockMvc mvc;

	@Autowired
	private ApplicationEventPublisher events;

	@DynamicPropertySource
	static void jira(DynamicPropertyRegistry registry) {
		registry.add("projectbrain.jira.token-key", () -> Base64.getEncoder().encodeToString(new byte[32]));
		registry.add("projectbrain.jira.base-url-override", JIRA::url);
	}

	@AfterAll
	static void stop() {
		JIRA.close();
	}

	@BeforeEach
	void reset() {
		JIRA.clear();
		JIRA.on("GET", "/rest/api/3/myself", 200, "{\"accountId\":\"bot\"}")
			.on("GET", "/rest/api/3/project/SHOP", 200, "{\"key\":\"SHOP\"}")
			.on("POST", "/rest/api/3/issue/SHOP-1/remotelink", 201, "{}")
			.on("GET", "/rest/api/3/issue/SHOP-1/transitions", 200,
					"{\"transitions\":[{\"id\":\"11\",\"to\":{\"statusCategory\":{\"key\":\"indeterminate\"}}},"
							+ "{\"id\":\"31\",\"to\":{\"statusCategory\":{\"key\":\"done\"}}}]}")
			.on("POST", "/rest/api/3/issue/SHOP-1/transitions", 204, "")
			.on("POST", "/rest/api/3/issue/SHOP-1/comment", 201, "{}");
	}

	@Test
	void theOwnerConnectsJiraAndTheTokenStaysSecret() throws Exception {
		Fixture f = fixture();

		connect(f, f.owner).andExpect(status().isOk())
			.andExpect(jsonPath("$.connected").value(true))
			.andExpect(jsonPath("$.siteUrl").value(SITE))
			.andExpect(jsonPath("$.accountEmail").value("bot@example.test"))
			.andExpect(jsonPath("$.apiToken").doesNotExist());

		String auth = JIRA.requests("GET", "/rest/api/3/myself").get(0).authorization();
		assertThat(auth).isEqualTo("Basic " + Base64.getEncoder()
			.encodeToString("bot@example.test:jira-secret".getBytes(StandardCharsets.UTF_8)));
		String body = mvc.perform(get(connectionUrl(f)).with(as(f.admin))).andExpect(status().isOk())
			.andReturn().getResponse().getContentAsString();
		assertThat(body).doesNotContain("jira-secret");
		assertThat(countRows("SELECT count(*) FROM brain.jira_connections WHERE organization_id = ? "
				+ "AND position(convert_to('jira-secret', 'UTF8') in token_ciphertext) = 0", f.org)).isEqualTo(1);
		assertThat(countRows("SELECT count(*) FROM brain.audit_events WHERE organization_id = ? "
				+ "AND action = 'JIRA_CONNECTED' AND metadata::text NOT LIKE '%jira-secret%'", f.org)).isEqualTo(1);
	}

	@Test
	void onlyTheOwnerConnectsAndMembersCannotSeeIt() throws Exception {
		Fixture f = fixture();

		connect(f, f.admin).andExpect(status().isForbidden());
		mvc.perform(get(connectionUrl(f)).with(as(f.member))).andExpect(status().isForbidden());
		mvc.perform(delete(connectionUrl(f)).with(as(f.admin))).andExpect(status().isForbidden());
	}

	@Test
	void aSiteOutsideAtlassianOrWrongCredentialsAreRefused() throws Exception {
		Fixture f = fixture();

		mvc.perform(put(connectionUrl(f)).with(as(f.owner)).contentType(MediaType.APPLICATION_JSON)
			.content("{\"siteUrl\":\"https://evil.example\",\"accountEmail\":\"a@b.c\",\"apiToken\":\"x\"}"))
			.andExpect(status().isUnprocessableEntity());
		JIRA.on("GET", "/rest/api/3/myself", 401, "{}");
		connect(f, f.owner).andExpect(status().isUnprocessableEntity())
			.andExpect(jsonPath("$.detail").value("Jira did not accept that email and API token."));
		assertThat(countRows("SELECT count(*) FROM brain.jira_connections WHERE organization_id = ?", f.org)).isZero();
	}

	@Test
	void bugsImportAsDefectsWithASeverityFromTheirPriority() throws Exception {
		Fixture f = connectedAndLinked();
		JIRA.on("GET", "/rest/api/3/search/jql?jql=project+%3D+SHOP+AND+statusCategory+%21%3D+Done+ORDER+BY+created+ASC"
				+ "&fields=summary,description,issuetype,priority&maxResults=100", 200, """
				{"issues":[
				  {"key":"SHOP-7","fields":{"summary":"Crash on pay","issuetype":{"name":"Bug"},"priority":{"name":"Highest"}}},
				  {"key":"SHOP-8","fields":{"summary":"Typo","issuetype":{"name":"bug"}}},
				  {"key":"SHOP-9","fields":{"summary":"Low one","issuetype":{"name":"Bug"},"priority":{"name":"Lowest"}}},
				  {"key":"SHOP-10","fields":{"summary":"New page","issuetype":{"name":"Story"},"priority":{"name":"High"}}}],
				 "isLast":true}
				""");

		mvc.perform(post(projectUrl(f) + "/jira/import").with(as(f.member))).andExpect(status().isOk())
			.andExpect(jsonPath("$.created").value(4));

		assertThat(severity(f, "SHOP-7")).isEqualTo("DEFECT CRITICAL");
		assertThat(severity(f, "SHOP-8")).isEqualTo("DEFECT MEDIUM");
		assertThat(severity(f, "SHOP-9")).isEqualTo("DEFECT LOW");
		assertThat(severity(f, "SHOP-10")).isEqualTo("TASK -");
	}

	private static String severity(Fixture f, String key) throws Exception {
		try (var admin = adminConnection(); var statement = admin.prepareStatement(
				"SELECT task_type || ' ' || coalesce(severity, '-') FROM brain.tasks WHERE project_id = ? AND jira_issue_key = ?")) {
			statement.setObject(1, f.project);
			statement.setString(2, key);
			try (var rows = statement.executeQuery()) {
				rows.next();
				return rows.getString(1);
			}
		}
	}

	@Test
	void importingCreatesNewTasksAndSkipsOnesAlreadyImported() throws Exception {
		Fixture f = connectedAndLinked();
		execute("INSERT INTO brain.tasks (id, organization_id, project_id, title, status, created_by, jira_issue_key) "
				+ "VALUES (?, ?, ?, 'Old', 'TODO', ?, 'SHOP-2')", UUID.randomUUID(), f.org, f.project, f.owner);
		JIRA.on("GET", "/rest/api/3/search/jql?jql=project+%3D+SHOP+AND+statusCategory+%21%3D+Done+ORDER+BY+created+ASC"
				+ "&fields=summary,description,issuetype,priority&maxResults=100", 200, """
				{"issues":[
				  {"key":"SHOP-1","fields":{"summary":"Add a login page","description":{"type":"doc","version":1,
				    "content":[{"type":"paragraph","content":[{"type":"text","text":"People sign in"},
				    {"type":"text","text":" with email."}]},{"type":"paragraph","content":[{"type":"text","text":"Second."}]}]}}},
				  {"key":"SHOP-2","fields":{"summary":"Already here","description":null}}],
				 "isLast":true}
				""");

		mvc.perform(post(projectUrl(f) + "/jira/import").with(as(f.member)))
			.andExpect(status().isOk())
			.andExpect(jsonPath("$.created").value(1))
			.andExpect(jsonPath("$.skipped").value(1));

		assertThat(countRows("SELECT count(*) FROM brain.tasks WHERE project_id = ? AND jira_issue_key = 'SHOP-1' "
				+ "AND title = 'Add a login page' AND description = 'People sign in with email.\nSecond.' "
				+ "AND status = 'BACKLOG' AND responsible_job_role_id IS NULL", f.project)).isEqualTo(1);
		assertThat(countRows("SELECT count(*) FROM brain.task_contracts c JOIN brain.tasks t ON t.id = c.task_id "
				+ "WHERE t.jira_issue_key = 'SHOP-1' AND t.project_id = ?", f.project)).isZero();
		assertThat(countRows("SELECT count(*) FROM brain.audit_events WHERE organization_id = ? "
				+ "AND action = 'JIRA_IMPORTED'", f.org)).isEqualTo(1);
	}

	@Test
	void anOpenedPullRequestIsLinkedOnTheTicket() throws Exception {
		Fixture f = connectedAndLinked();
		UUID task = jiraTask(f);

		events.publishEvent(new PullRequestOpenedEvent(f.org, task, 5, "https://github.com/acme/shop/pull/5"));

		JsonNode link = json.readTree(JIRA.requests("POST", "/rest/api/3/issue/SHOP-1/remotelink").get(0).body());
		assertThat(link.get("object").get("url").asString()).isEqualTo("https://github.com/acme/shop/pull/5");
		assertThat(link.get("object").get("title").asString()).isEqualTo("Pull request #5");
		mvc.perform(get(ORGS + "/" + f.org + "/tasks/" + task + "/jira").with(as(f.member)))
			.andExpect(status().isOk())
			.andExpect(jsonPath("$.key").value("SHOP-1"))
			.andExpect(jsonPath("$.url").value(SITE + "/browse/SHOP-1"))
			.andExpect(jsonPath("$.prLinked").value(true))
			.andExpect(jsonPath("$.lastError").doesNotExist());
	}

	@Test
	void aDeliveredTaskMovesItsTicketToDone() throws Exception {
		Fixture f = connectedAndLinked();
		UUID task = jiraTask(f);

		events.publishEvent(new TaskDeliveredEvent(f.org, task));

		JsonNode move = json.readTree(JIRA.requests("POST", "/rest/api/3/issue/SHOP-1/transitions").get(0).body());
		assertThat(move.get("transition").get("id").asString()).isEqualTo("31");
		mvc.perform(get(ORGS + "/" + f.org + "/tasks/" + task + "/jira").with(as(f.member)))
			.andExpect(jsonPath("$.doneSynced").value(true));
	}

	@Test
	void approvingATaskWithoutAPullRequestAlsoMovesItsTicketToDone() throws Exception {
		Fixture f = connectedAndLinked();
		UUID role = seedJobRole(f.org, "Writer", true);
		UUID task = UUID.randomUUID();
		execute("INSERT INTO brain.tasks (id, organization_id, project_id, title, status, created_by, "
				+ "responsible_job_role_id, jira_issue_key) VALUES (?, ?, ?, 'Write docs', 'IN_REVIEW', ?, ?, 'SHOP-1')",
				task, f.org, f.project, f.owner, role);
		execute("INSERT INTO brain.task_reviews (id, organization_id, project_id, task_id, task_version, action, "
				+ "actor_id, job_role_id) VALUES (?, ?, ?, ?, 0, 'SUBMITTED', ?, ?)", UUID.randomUUID(), f.org, f.project,
				task, f.member, role);

		mvc.perform(post(ORGS + "/" + f.org + "/tasks/" + task + "/approve").with(as(f.owner))
			.contentType(MediaType.APPLICATION_JSON)
			.content("{\"version\":0}"))
			.andExpect(status().isOk())
			.andExpect(jsonPath("$.status").value("DONE"));

		assertThat(JIRA.requests("POST", "/rest/api/3/issue/SHOP-1/transitions")).hasSize(1);
	}

	@Test
	void withoutADoneTransitionACommentIsAddedAndAWarningShown() throws Exception {
		Fixture f = connectedAndLinked();
		UUID task = jiraTask(f);
		JIRA.on("GET", "/rest/api/3/issue/SHOP-1/transitions", 200, "{\"transitions\":[]}");

		events.publishEvent(new TaskDeliveredEvent(f.org, task));

		assertThat(JIRA.requests("POST", "/rest/api/3/issue/SHOP-1/comment").get(0).body()).contains("Done in Project Brain");
		mvc.perform(get(ORGS + "/" + f.org + "/tasks/" + task + "/jira").with(as(f.member)))
			.andExpect(jsonPath("$.lastError").value("Jira has no Done transition here, so a comment was added instead."));
	}

	@Test
	void aJiraFailureIsShownAndRetryClearsIt() throws Exception {
		Fixture f = connectedAndLinked();
		UUID task = jiraTask(f);
		JIRA.on("POST", "/rest/api/3/issue/SHOP-1/remotelink", 503, "{}");

		events.publishEvent(new PullRequestOpenedEvent(f.org, task, 5, "https://github.com/acme/shop/pull/5"));

		mvc.perform(get(ORGS + "/" + f.org + "/tasks/" + task + "/jira").with(as(f.member)))
			.andExpect(jsonPath("$.prLinked").value(false))
			.andExpect(jsonPath("$.lastError").value("Jira did not answer. Try again."));
		JIRA.on("POST", "/rest/api/3/issue/SHOP-1/remotelink", 201, "{}");
		execute("INSERT INTO brain.task_pull_requests (id, organization_id, project_id, task_id, repository_id, branch, "
				+ "number, url, state, head_sha) VALUES (?, ?, ?, ?, ?, 'pb/x', 5, 'https://github.com/acme/shop/pull/5', "
				+ "'OPEN', 'abc1234')", UUID.randomUUID(), f.org, f.project, task, UUID.randomUUID());

		mvc.perform(post(ORGS + "/" + f.org + "/tasks/" + task + "/jira/retry").with(as(f.member)))
			.andExpect(status().isOk())
			.andExpect(jsonPath("$.prLinked").value(true))
			.andExpect(jsonPath("$.lastError").doesNotExist());
	}

	@Test
	void anotherOrganizationCannotUseTheConnection() throws Exception {
		Fixture f = connectedAndLinked();
		Fixture other = fixture();

		mvc.perform(get(connectionUrl(f)).with(as(other.owner))).andExpect(status().isNotFound());
		mvc.perform(post(projectUrl(f) + "/jira/import").with(as(other.owner))).andExpect(status().isNotFound());
	}

	private record Fixture(UUID owner, UUID admin, UUID member, UUID org, UUID project) {
	}

	private static Fixture fixture() throws Exception {
		UUID owner = seedProfile();
		UUID org = seedOrg(owner);
		return new Fixture(owner, seedMember(org, "ADMIN"), seedMember(org, "MEMBER"), org,
				seedProject(org, owner, "ACTIVE"));
	}

	private Fixture connectedAndLinked() throws Exception {
		Fixture f = fixture();
		connect(f, f.owner).andExpect(status().isOk());
		mvc.perform(put(projectUrl(f) + "/jira").with(as(f.admin)).contentType(MediaType.APPLICATION_JSON)
			.content("{\"jiraProjectKey\":\"SHOP\"}"))
			.andExpect(status().isOk())
			.andExpect(jsonPath("$.jiraProjectKey").value("SHOP"));
		return f;
	}

	private static UUID jiraTask(Fixture f) throws Exception {
		UUID task = UUID.randomUUID();
		execute("INSERT INTO brain.tasks (id, organization_id, project_id, title, status, created_by, jira_issue_key) "
				+ "VALUES (?, ?, ?, 'Add login', 'DONE', ?, 'SHOP-1')", task, f.org, f.project, f.owner);
		return task;
	}

	private ResultActions connect(Fixture f, UUID user) throws Exception {
		return mvc.perform(put(connectionUrl(f)).with(as(user)).contentType(MediaType.APPLICATION_JSON)
			.content("{\"siteUrl\":\"" + SITE + "\",\"accountEmail\":\"bot@example.test\",\"apiToken\":\"jira-secret\"}"));
	}

	private static String connectionUrl(Fixture f) {
		return ORGS + "/" + f.org + "/jira-connection";
	}

	private static String projectUrl(Fixture f) {
		return ORGS + "/" + f.org + "/projects/" + f.project;
	}

}
