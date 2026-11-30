package com.projectbrain;

import static com.projectbrain.support.GitHubTestSupport.GITHUB;
import static org.assertj.core.api.Assertions.assertThat;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.delete;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.get;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.post;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.put;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.jsonPath;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.status;

import java.util.UUID;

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
import tools.jackson.databind.json.JsonMapper;

@SpringBootTest
@AutoConfigureMockMvc
@TestPropertySource(properties = { "SUPABASE_URL=http://127.0.0.1:1", "APP_CORS_ALLOWED_ORIGINS=http://localhost:5173" })
class RepositoryApiTest extends TeamApiTestBase {

	private static final String CANNOT_SEE = "The Project Brain GitHub app cannot see that repository. Install it on the repository first.";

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
	void anUnlinkedProjectShowsTheInstallLink() throws Exception {
		UUID owner = seedProfile();
		UUID org = seedOrg(owner);
		UUID project = seedProject(org, owner, "ACTIVE");

		mvc.perform(get(repoUrl(org, project)).with(as(owner)))
			.andExpect(status().isOk())
			.andExpect(jsonPath("$.configured").value(true))
			.andExpect(jsonPath("$.linked").value(false))
			.andExpect(jsonPath("$.installUrl").value("https://github.com/apps/project-brain-test/installations/new"));
	}

	@Test
	void theOwnerLinksAPrivateRepository() throws Exception {
		UUID owner = seedProfile();
		UUID org = seedOrg(owner);
		UUID project = seedProject(org, owner, "ACTIVE");

		link(owner, org, project, "acme", "shop").andExpect(status().isOk())
			.andExpect(jsonPath("$.linked").value(true))
			.andExpect(jsonPath("$.owner").value("acme"))
			.andExpect(jsonPath("$.name").value("shop"))
			.andExpect(jsonPath("$.defaultBranch").value("main"));

		assertThat(countRows("SELECT count(*) FROM brain.project_repositories WHERE project_id = ? AND github_repo_id = 42 "
				+ "AND installation_id = ?", project, installationOf(org))).isEqualTo(1);
		String tokenRequest = GITHUB.requests("POST", "/app/installations/" + installationOf(org) + "/access_tokens")
			.get(0)
			.body();
		assertThat(JsonMapper.builder().build().readTree(tokenRequest).get("repositories").get(0).asString())
			.isEqualTo("shop");
		assertThat(countRows("SELECT count(*) FROM brain.audit_events WHERE organization_id = ? "
				+ "AND action = 'REPOSITORY_LINKED' AND metadata::text NOT LIKE '%ghs_%'", org)).isEqualTo(1);
		mvc.perform(get(repoUrl(org, project)).with(as(owner))).andExpect(jsonPath("$.owner").value("acme"));
	}

	@Test
	void aMemberCannotLinkButCanSeeTheLink() throws Exception {
		UUID owner = seedProfile();
		UUID org = seedOrg(owner);
		UUID member = seedMember(org, "MEMBER");
		UUID project = seedProject(org, owner, "ACTIVE");

		link(member, org, project, "acme", "shop").andExpect(status().isForbidden());
		link(owner, org, project, "acme", "shop").andExpect(status().isOk());
		mvc.perform(get(repoUrl(org, project)).with(as(member))).andExpect(jsonPath("$.linked").value(true));
		mvc.perform(delete(repoUrl(org, project)).with(as(member))).andExpect(status().isForbidden());
	}

	@Test
	void anAdminCanLink() throws Exception {
		UUID owner = seedProfile();
		UUID org = seedOrg(owner);
		UUID admin = seedMember(org, "ADMIN");
		UUID project = seedProject(org, owner, "ACTIVE");

		link(admin, org, project, "acme", "shop").andExpect(status().isOk());
	}

	@Test
	void aPublicRepositoryIsRefused() throws Exception {
		UUID owner = seedProfile();
		UUID org = seedOrg(owner);
		UUID project = seedProject(org, owner, "ACTIVE");
		GITHUB.on("GET", "/repos/acme/open", 200, "{\"id\":43,\"default_branch\":\"main\",\"private\":false}");

		link(owner, org, project, "acme", "open").andExpect(status().isUnprocessableEntity())
			.andExpect(jsonPath("$.detail").value("Link a private repository."));
	}

	@Test
	void aRepositoryTheAppCannotSeeIsRefused() throws Exception {
		UUID owner = seedProfile();
		UUID org = seedOrg(owner);
		UUID project = seedProject(org, owner, "ACTIVE");

		link(owner, org, project, "acme", "hidden").andExpect(status().isUnprocessableEntity())
			.andExpect(jsonPath("$.detail").value(CANNOT_SEE));
		long refused = installationOf(org) + 500_000;
		GITHUB.on("POST", "/app/installations/" + refused + "/access_tokens", 422, "{}");
		mvc.perform(put(repoUrl(org, project)).with(as(owner)).contentType(MediaType.APPLICATION_JSON)
			.content("{\"owner\":\"acme\",\"name\":\"shop\",\"installationId\":" + refused + "}"))
			.andExpect(status().isUnprocessableEntity())
			.andExpect(jsonPath("$.detail").value(CANNOT_SEE));
		assertThat(countRows("SELECT count(*) FROM brain.project_repositories WHERE project_id = ?", project)).isZero();
	}

	@Test
	void invalidNamesAreRefusedBeforeCallingGitHub() throws Exception {
		UUID owner = seedProfile();
		UUID org = seedOrg(owner);
		UUID project = seedProject(org, owner, "ACTIVE");

		link(owner, org, project, "acme", "../shop").andExpect(status().isUnprocessableEntity());
		assertThat(GITHUB.requests()).isEmpty();
	}

	@Test
	void anInstallationLinkedByOneOrganizationCannotBeUsedByAnother() throws Exception {
		UUID owner = seedProfile();
		UUID org = seedOrg(owner);
		UUID project = seedProject(org, owner, "ACTIVE");
		UUID otherOwner = seedProfile();
		UUID otherOrg = seedOrg(otherOwner);
		UUID otherProject = seedProject(otherOrg, otherOwner, "ACTIVE");
		long shared = installationOf(org);
		link(owner, org, project, "acme", "shop", shared).andExpect(status().isOk());
		UUID secondProject = seedProject(org, owner, "ACTIVE");

		link(otherOwner, otherOrg, otherProject, "acme", "shop", shared).andExpect(status().isUnprocessableEntity())
			.andExpect(jsonPath("$.detail")
				.value("That GitHub app installation is already linked to another organization."));
		link(owner, org, secondProject, "acme", "shop", shared).andExpect(status().isOk());
		assertThat(countRows("SELECT count(*) FROM brain.project_repositories WHERE organization_id = ?", otherOrg))
			.isZero();
	}

	@Test
	void recheckFollowsAMovedRepository() throws Exception {
		UUID owner = seedProfile();
		UUID org = seedOrg(owner);
		UUID project = seedProject(org, owner, "ACTIVE");
		link(owner, org, project, "acme", "shop").andExpect(status().isOk());
		GITHUB.on("GET", "/repos/client-co/shop", 200, "{\"id\":42,\"default_branch\":\"trunk\",\"private\":true}");

		mvc.perform(post(repoUrl(org, project) + "/recheck").with(as(owner)).contentType(MediaType.APPLICATION_JSON)
			.content("{\"owner\":\"client-co\"}"))
			.andExpect(status().isOk())
			.andExpect(jsonPath("$.owner").value("client-co"))
			.andExpect(jsonPath("$.defaultBranch").value("trunk"));
		assertThat(countRows("SELECT count(*) FROM brain.audit_events WHERE organization_id = ? "
				+ "AND action = 'REPOSITORY_RECHECKED'", org)).isEqualTo(1);
	}

	@Test
	void recheckRefusesADifferentRepository() throws Exception {
		UUID owner = seedProfile();
		UUID org = seedOrg(owner);
		UUID project = seedProject(org, owner, "ACTIVE");
		link(owner, org, project, "acme", "shop").andExpect(status().isOk());
		GitHubTestSupport.privateRepository("acme", "other", 99);

		mvc.perform(post(repoUrl(org, project) + "/recheck").with(as(owner)).contentType(MediaType.APPLICATION_JSON)
			.content("{\"name\":\"other\"}"))
			.andExpect(status().isUnprocessableEntity())
			.andExpect(jsonPath("$.detail").value("That is a different repository. Unlink this one and link the new one."));
	}

	@Test
	void unlinkIsRefusedWhileACodingRunIsActive() throws Exception {
		UUID owner = seedProfile();
		UUID org = seedOrg(owner);
		UUID project = seedProject(org, owner, "ACTIVE");
		link(owner, org, project, "acme", "shop").andExpect(status().isOk());
		UUID run = seedCodingRun(org, project, owner);

		mvc.perform(delete(repoUrl(org, project)).with(as(owner)))
			.andExpect(status().isConflict())
			.andExpect(jsonPath("$.detail").value("A coding agent is running on this project. Wait for it to finish."));

		execute("UPDATE brain.ai_runs SET status = 'SUCCEEDED' WHERE id = ?", run);
		mvc.perform(delete(repoUrl(org, project)).with(as(owner))).andExpect(status().isNoContent());
		assertThat(countRows("SELECT count(*) FROM brain.project_repositories WHERE project_id = ?", project)).isZero();
		assertThat(countRows("SELECT count(*) FROM brain.audit_events WHERE organization_id = ? "
				+ "AND action = 'REPOSITORY_UNLINKED'", org)).isEqualTo(1);
	}

	@Test
	void anotherOrganizationsProjectIsNotFound() throws Exception {
		UUID owner = seedProfile();
		UUID org = seedOrg(owner);
		UUID otherOwner = seedProfile();
		UUID otherOrg = seedOrg(otherOwner);
		UUID otherProject = seedProject(otherOrg, otherOwner, "ACTIVE");

		mvc.perform(get(repoUrl(org, otherProject)).with(as(owner))).andExpect(status().isNotFound());
		link(owner, otherOrg, otherProject, "acme", "shop").andExpect(status().isNotFound());
		assertThat(GITHUB.requests()).isEmpty();
	}

	@Test
	void ownersAndAdminsSeeWhichWorkerRunnerIsSetUp() throws Exception {
		UUID owner = seedProfile();
		UUID org = seedOrg(owner);
		UUID member = seedMember(org, "MEMBER");

		mvc.perform(get(ORGS + "/" + org + "/worker-runner").with(as(owner)))
			.andExpect(status().isOk())
			.andExpect(jsonPath("$.runner").value("docker"))
			.andExpect(jsonPath("$.configured").value(true))
			.andExpect(jsonPath("$.githubConfigured").value(true));
		mvc.perform(get(ORGS + "/" + org + "/worker-runner").with(as(member))).andExpect(status().isForbidden());
	}

	/** Each organization installs the app once, so each gets its own installation number here. */
	private ResultActions link(UUID user, UUID org, UUID project, String owner, String name) throws Exception {
		return link(user, org, project, owner, name, installationOf(org));
	}

	private ResultActions link(UUID user, UUID org, UUID project, String owner, String name, long installation)
			throws Exception {
		GITHUB.on("POST", "/app/installations/" + installation + "/access_tokens", 201,
				"{\"token\":\"ghs_test\",\"expires_at\":\"2999-01-01T00:00:00Z\"}");
		return mvc.perform(put(repoUrl(org, project)).with(as(user)).contentType(MediaType.APPLICATION_JSON)
			.content("{\"owner\":\"" + owner + "\",\"name\":\"" + name + "\",\"installationId\":" + installation
					+ "}"));
	}

	private final java.util.Map<UUID, Long> installations = new java.util.HashMap<>();

	private static final java.util.concurrent.atomic.AtomicLong NEXT_INSTALLATION = new java.util.concurrent.atomic.AtomicLong(1000);

	private long installationOf(UUID org) {
		return installations.computeIfAbsent(org, key -> NEXT_INSTALLATION.incrementAndGet());
	}

	private static String repoUrl(UUID org, UUID project) {
		return ORGS + "/" + org + "/projects/" + project + "/repository";
	}

	/** An active agent run whose contract delivers a pull request. */
	private static UUID seedCodingRun(UUID org, UUID project, UUID user) throws Exception {
		UUID role = seedJobRole(org, "Backend " + UUID.randomUUID(), true);
		UUID task = UUID.randomUUID();
		execute("INSERT INTO brain.tasks (id, organization_id, project_id, title, status, created_by, "
				+ "responsible_job_role_id) VALUES (?, ?, ?, 'Task', 'IN_PROGRESS', ?, ?)", task, org, project, user, role);
		execute("INSERT INTO brain.task_contracts (id, organization_id, project_id, task_id, version, goal, "
				+ "acceptance_criteria, output_kind, checks, created_by) VALUES (?, ?, ?, ?, 1, 'Goal', '[\"Works\"]'::jsonb, "
				+ "'CODE_CHANGE', ARRAY[]::text[], ?)", UUID.randomUUID(), org, project, task, user);
		UUID agent = UUID.randomUUID();
		UUID version = UUID.randomUUID();
		execute("INSERT INTO brain.agent_definitions (id, organization_id, key, name, approver_job_role_id, created_by) "
				+ "VALUES (?, ?, 'CUSTOM_CODER', 'Coder', ?, ?)", agent, org, role, user);
		execute("INSERT INTO brain.agent_definition_versions (id, organization_id, agent_id, version, role_prompt, "
				+ "allowed_tools, provider, model, output_kind, created_by) VALUES (?, ?, ?, 1, 'P', ARRAY['list_tasks'], "
				+ "'groq', 'm', 'CODE_CHANGE', ?)", version, org, agent, user);
		UUID run = UUID.randomUUID();
		execute("INSERT INTO brain.ai_runs (id, organization_id, project_id, run_type, status, task_id, agent_version_id, "
				+ "contract_version, previous_task_status, requested_by) VALUES (?, ?, ?, 'AGENT', 'RUNNING', ?, ?, 1, "
				+ "'TODO', ?)", run, org, project, task, version, user);
		return run;
	}

}
