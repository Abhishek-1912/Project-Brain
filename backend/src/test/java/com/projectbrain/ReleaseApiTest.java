package com.projectbrain;

import static com.projectbrain.support.GitHubTestSupport.GITHUB;
import static org.assertj.core.api.Assertions.assertThat;
import static org.hamcrest.Matchers.containsString;
import static org.hamcrest.Matchers.hasSize;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.delete;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.get;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.patch;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.post;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.put;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.jsonPath;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.status;

import java.util.UUID;

import com.jayway.jsonpath.JsonPath;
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
@TestPropertySource(properties = { "SUPABASE_URL=http://127.0.0.1:1", "APP_CORS_ALLOWED_ORIGINS=http://localhost:5173",
		"projectbrain.worker.watchdog-enabled=false", "projectbrain.github.watch-enabled=false" })
class ReleaseApiTest extends TeamApiTestBase {

	private static final String REPO = "/repos/acme/shop";

	private static final String SIGNED = "A signed-off release cannot be changed.";

	private static final String ADD_ERROR = "Only Done tasks that are not in another release can be added.";

	private final JsonMapper json = JsonMapper.builder().build();

	@Autowired
	private MockMvc mvc;

	@DynamicPropertySource
	static void github(DynamicPropertyRegistry registry) {
		GitHubTestSupport.register(registry);
	}

	@BeforeEach
	void reset() {
		GITHUB.clear();
		GitHubTestSupport.privateRepository("acme", "shop", 42);
		GITHUB.on("GET", REPO + "/git/ref/heads/main", 200, "{\"object\":{\"sha\":\"main111\"}}")
			.on("POST", REPO + "/git/refs", 201, "{}")
			.on("GET", REPO + "/releases/tags/v1", 404, "{}")
			.on("POST", REPO + "/releases", 201, "{\"html_url\":\"https://github.com/acme/shop/releases/tag/v1\"}");
	}

	@Test
	void ownersAndAdminsCreateReleasesWithUniqueNames() throws Exception {
		Fixture f = fixture();
		create(f, f.member, "v1").andExpect(status().isForbidden());
		create(f, f.admin, "  v1 ").andExpect(status().isCreated())
			.andExpect(jsonPath("$.name").value("v1"))
			.andExpect(jsonPath("$.status").value("DRAFT"))
			.andExpect(jsonPath("$.items", hasSize(0)));
		create(f, f.owner, "V1").andExpect(status().isConflict())
			.andExpect(jsonPath("$.detail").value("A release with that name already exists."));
		create(f, f.owner, "   ").andExpect(status().isUnprocessableContent());
		create(f, f.owner, "x".repeat(81)).andExpect(status().isUnprocessableContent());

		mvc.perform(get(ORGS + "/" + f.org + "/projects/" + f.project + "/releases").with(as(f.member)))
			.andExpect(status().isOk())
			.andExpect(jsonPath("$", hasSize(1)))
			.andExpect(jsonPath("$[0].itemCount").value(0));
		assertThat(countRows("SELECT count(*) FROM brain.audit_events WHERE organization_id = ? "
				+ "AND action = 'RELEASE_CREATED'", f.org)).isEqualTo(1);
	}

	@Test
	void onlyDoneUnreleasedTasksOfTheProjectCanBeAdded() throws Exception {
		Fixture f = fixture();
		UUID done = seedTask(f, "Add login", "DONE");
		UUID open = seedTask(f, "Open work", "IN_PROGRESS");
		UUID otherProject = seedProject(f.org, f.owner, "ACTIVE");
		UUID foreign = seedTask(f.org, otherProject, f.role, f.owner, "Elsewhere", "DONE");
		UUID first = release(f, "v1");
		UUID second = release(f, "v2");

		available(f).andExpect(jsonPath("$", hasSize(1))).andExpect(jsonPath("$[0].title").value("Add login"));
		items(f, f.member, first, done).andExpect(status().isForbidden());
		items(f, f.owner, first, open).andExpect(status().isUnprocessableContent())
			.andExpect(jsonPath("$.detail").value(ADD_ERROR));
		items(f, f.owner, first, foreign).andExpect(status().isUnprocessableContent());
		items(f, f.owner, first, done, done).andExpect(status().isOk())
			.andExpect(jsonPath("$.items", hasSize(1)))
			.andExpect(jsonPath("$.items[0].title").value("Add login"))
			.andExpect(jsonPath("$.items[0].type").value("TASK"));
		items(f, f.owner, second, done).andExpect(status().isUnprocessableContent())
			.andExpect(jsonPath("$.detail").value(ADD_ERROR));
		available(f).andExpect(jsonPath("$", hasSize(0)));
		// Replacing the list frees what was left out.
		items(f, f.owner, first).andExpect(status().isOk()).andExpect(jsonPath("$.items", hasSize(0)));
		available(f).andExpect(jsonPath("$", hasSize(1)));
	}

	@Test
	void draftNotesAreBuiltFromItemsAndOpenDefects() throws Exception {
		Fixture f = fixture();
		UUID work = seedTask(f, "Add login", "DONE");
		UUID fixed = seedDefect(f, "Crash on pay", "CRITICAL", "DONE");
		seedDefect(f, "Typo", "LOW", "TODO");
		UUID release = release(f, "v1");
		items(f, f.owner, release, work, fixed).andExpect(status().isOk());

		mvc.perform(post(url(f, release) + "/notes/draft").with(as(f.admin)))
			.andExpect(status().isOk())
			.andExpect(jsonPath("$.notes").value(containsString("- Add login")))
			.andExpect(jsonPath("$.notes").value(containsString("- Crash on pay (Critical)")))
			.andExpect(jsonPath("$.notes").value(containsString("## Known issues\n\n- Typo (Low)")));
		assertThat(countRows("SELECT count(*) FROM brain.releases WHERE id = ? AND notes IS NULL", release))
			.isEqualTo(1);
		mvc.perform(post(url(f, release) + "/notes/draft").with(as(f.member))).andExpect(status().isForbidden());
	}

	@Test
	void draftsCanBeEditedAndDeleted() throws Exception {
		Fixture f = fixture();
		UUID done = seedTask(f, "Add login", "DONE");
		UUID release = release(f, "v1");
		edit(f, f.admin, release, "{\"notes\":\"Hello\",\"name\":\"v1.1\",\"version\":%d}").andExpect(status().isOk())
			.andExpect(jsonPath("$.notes").value("Hello"))
			.andExpect(jsonPath("$.name").value("v1.1"));
		edit(f, f.admin, release, "{\"notes\":\"Late\",\"version\":0}").andExpect(status().isConflict());
		edit(f, f.admin, release, "{\"notes\":\"" + "x".repeat(50_001) + "\",\"version\":%d}")
			.andExpect(status().isUnprocessableContent());
		items(f, f.owner, release, done).andExpect(status().isOk());

		mvc.perform(delete(url(f, release)).with(as(f.member))).andExpect(status().isForbidden());
		mvc.perform(delete(url(f, release)).with(as(f.admin))).andExpect(status().isNoContent());
		available(f).andExpect(jsonPath("$", hasSize(1)));
		assertThat(countRows("SELECT count(*) FROM brain.audit_events WHERE entity_id = ? "
				+ "AND action IN ('RELEASE_UPDATED', 'RELEASE_DELETED') AND metadata::text NOT LIKE '%Hello%'", release))
			.isEqualTo(3);
	}

	@Test
	void onlyTheOwnerSignsOffAndTheReleaseIsThenLocked() throws Exception {
		Fixture f = fixture();
		UUID done = seedTask(f, "Add login", "DONE");
		UUID release = release(f, "v1");
		signOff(f, f.owner, release, false).andExpect(status().isUnprocessableContent())
			.andExpect(jsonPath("$.detail").value("Add at least one task before signing off."));
		items(f, f.owner, release, done).andExpect(status().isOk());
		signOff(f, f.admin, release, false).andExpect(status().isForbidden());

		signOff(f, f.owner, release, false).andExpect(status().isOk())
			.andExpect(jsonPath("$.status").value("SIGNED_OFF"))
			.andExpect(jsonPath("$.signedOffBy").value(f.owner.toString()))
			.andExpect(jsonPath("$.gitTag").value((Object) null))
			.andExpect(jsonPath("$.githubError").value((Object) null));

		edit(f, f.owner, release, "{\"notes\":\"x\",\"version\":%d}").andExpect(status().isConflict())
			.andExpect(jsonPath("$.detail").value(SIGNED));
		items(f, f.owner, release).andExpect(status().isConflict()).andExpect(jsonPath("$.detail").value(SIGNED));
		mvc.perform(delete(url(f, release)).with(as(f.owner))).andExpect(status().isConflict());
		signOff(f, f.owner, release, false).andExpect(status().isConflict());
		assertThat(countRows("SELECT count(*) FROM brain.audit_events WHERE entity_id = ? "
				+ "AND action = 'RELEASE_SIGNED_OFF'", release)).isEqualTo(1);
		assertThat(GITHUB.requests("POST", REPO + "/git/refs")).isEmpty();
	}

	@Test
	void signOffNeedsEveryItemTested() throws Exception {
		Fixture f = fixture();
		UUID failed = seedTask(f, "Broken work", "DONE");
		seedRound(f, failed, 1, "FAILED", null);
		UUID untested = seedTask(f, "Never tested", "DONE");
		seedContract(f, untested, "CODE_CHANGE");
		UUID passed = seedTask(f, "Tested work", "DONE");
		seedRound(f, passed, 1, "FAILED", null);
		seedRound(f, passed, 2, "PASSED", null);
		UUID release = release(f, "v1");
		items(f, f.owner, release, failed, untested, passed).andExpect(status().isOk());

		signOff(f, f.owner, release, false).andExpect(status().isConflict())
			.andExpect(jsonPath("$.detail").value(containsString("Some items have not passed testing: ")))
			.andExpect(jsonPath("$.detail").value(containsString("Broken work")))
			.andExpect(jsonPath("$.detail").value(containsString("Never tested")))
			.andExpect(jsonPath("$.detail").value(org.hamcrest.Matchers.not(containsString("Tested work"))));

		items(f, f.owner, release, passed).andExpect(status().isOk());
		signOff(f, f.owner, release, false).andExpect(status().isOk());
	}

	@Test
	void workMergedAtAnotherCommitThanTheTestedOneIsUntested() throws Exception {
		Fixture f = fixture();
		UUID repo = seedRepository(f);
		UUID task = seedTask(f, "Late commit", "DONE");
		seedRound(f, task, 1, "PASSED", "tested1");
		execute("INSERT INTO brain.task_pull_requests (id, organization_id, project_id, task_id, repository_id, branch, "
				+ "number, url, state, head_sha) VALUES (?, ?, ?, ?, ?, 'pb/x', 5, "
				+ "'https://github.com/acme/shop/pull/5', 'MERGED', 'other22')", UUID.randomUUID(), f.org, f.project, task,
				repo);
		UUID release = release(f, "v1");
		items(f, f.owner, release, task).andExpect(status().isOk());

		signOff(f, f.owner, release, false).andExpect(status().isConflict())
			.andExpect(jsonPath("$.detail").value("Some items have not passed testing: Late commit."));
	}

	@Test
	void aReopenedItemBlocksSignOff() throws Exception {
		Fixture f = fixture();
		UUID done = seedTask(f, "Add login", "DONE");
		UUID release = release(f, "v1");
		items(f, f.owner, release, done).andExpect(status().isOk());
		execute("UPDATE brain.tasks SET status = 'IN_PROGRESS' WHERE id = ?", done);

		signOff(f, f.owner, release, false).andExpect(status().isConflict())
			.andExpect(jsonPath("$.detail").value("Some items are not Done: Add login."));
	}

	@Test
	void openSevereDefectsNeedConfirmation() throws Exception {
		Fixture f = fixture();
		UUID done = seedTask(f, "Add login", "DONE");
		seedDefect(f, "Crash on pay", "CRITICAL", "TODO");
		seedDefect(f, "Typo", "LOW", "TODO");
		UUID release = release(f, "v1");
		items(f, f.owner, release, done).andExpect(status().isOk());

		signOff(f, f.owner, release, false).andExpect(status().isConflict())
			.andExpect(jsonPath("$.code").value("OPEN_DEFECTS"))
			.andExpect(jsonPath("$.detail").value(containsString("Crash on pay")))
			.andExpect(jsonPath("$.detail").value(org.hamcrest.Matchers.not(containsString("Typo"))));
		signOff(f, f.owner, release, true).andExpect(status().isOk());
	}

	@Test
	void signOffTagsTheDefaultBranchAndCreatesAGitHubRelease() throws Exception {
		Fixture f = fixture();
		seedRepository(f);
		UUID done = seedTask(f, "Add login", "DONE");
		UUID release = release(f, "v1");
		items(f, f.owner, release, done).andExpect(status().isOk());
		edit(f, f.owner, release, "{\"notes\":\"What changed\",\"version\":%d}").andExpect(status().isOk());

		signOff(f, f.owner, release, false).andExpect(status().isOk())
			.andExpect(jsonPath("$.gitTag").value("v1"))
			.andExpect(jsonPath("$.githubReleaseUrl").value("https://github.com/acme/shop/releases/tag/v1"))
			.andExpect(jsonPath("$.githubError").value((Object) null));

		var tag = json.readTree(GITHUB.requests("POST", REPO + "/git/refs").get(0).body());
		assertThat(tag.get("ref").asString()).isEqualTo("refs/tags/v1");
		assertThat(tag.get("sha").asString()).isEqualTo("main111");
		var published = json.readTree(GITHUB.requests("POST", REPO + "/releases").get(0).body());
		assertThat(published.get("body").asString()).isEqualTo("What changed");
		assertThat(countRows("SELECT count(*) FROM brain.audit_events WHERE entity_id = ? "
				+ "AND action = 'RELEASE_GITHUB_PUBLISHED'", release)).isEqualTo(1);
		mvc.perform(post(url(f, release) + "/github/retry").with(as(f.owner))).andExpect(status().isConflict())
			.andExpect(jsonPath("$.detail").value("There is nothing to retry."));
	}

	@Test
	void aGitHubFailureKeepsTheSignOffAndRetryUsesTheSameCommit() throws Exception {
		Fixture f = fixture();
		seedRepository(f);
		UUID done = seedTask(f, "Add login", "DONE");
		UUID release = release(f, "v1");
		items(f, f.owner, release, done).andExpect(status().isOk());
		GITHUB.on("POST", REPO + "/releases", 502, "{}");

		signOff(f, f.owner, release, false).andExpect(status().isOk())
			.andExpect(jsonPath("$.status").value("SIGNED_OFF"))
			.andExpect(jsonPath("$.githubReleaseUrl").value((Object) null))
			.andExpect(jsonPath("$.githubError").value("GitHub could not publish the release. Try again."));

		// The default branch has moved on; the tag must still point at the signed-off commit.
		GITHUB.on("GET", REPO + "/git/ref/heads/main", 200, "{\"object\":{\"sha\":\"moved22\"}}")
			.on("POST", REPO + "/releases", 201, "{\"html_url\":\"https://github.com/acme/shop/releases/tag/v1\"}");
		mvc.perform(post(url(f, release) + "/github/retry").with(as(f.admin))).andExpect(status().isForbidden());
		mvc.perform(post(url(f, release) + "/github/retry").with(as(f.owner))).andExpect(status().isOk())
			.andExpect(jsonPath("$.githubError").value((Object) null))
			.andExpect(jsonPath("$.githubReleaseUrl").value("https://github.com/acme/shop/releases/tag/v1"));
		for (var request : GITHUB.requests("POST", REPO + "/git/refs")) {
			assertThat(request.body()).contains("main111").doesNotContain("moved22");
		}
	}

	@Test
	void aTagAtAnotherCommitIsReported() throws Exception {
		Fixture f = fixture();
		seedRepository(f);
		UUID done = seedTask(f, "Add login", "DONE");
		UUID release = release(f, "v1");
		items(f, f.owner, release, done).andExpect(status().isOk());
		GITHUB.on("POST", REPO + "/git/refs", 422, "{}")
			.on("GET", REPO + "/git/ref/tags/v1", 200, "{\"object\":{\"sha\":\"old0000\"}}");

		signOff(f, f.owner, release, false).andExpect(status().isOk())
			.andExpect(jsonPath("$.githubError").value("The tag v1 already exists at another commit."));
		assertThat(GITHUB.requests("POST", REPO + "/releases")).isEmpty();
	}

	@Test
	void releasedTasksCannotBeReopenedOrDeleted() throws Exception {
		Fixture f = fixture();
		UUID done = seedTask(f, "Add login", "DONE");
		UUID unroled = seedTask(f.org, f.project, null, f.owner, "Old task", "DONE");
		UUID release = release(f, "v1");
		items(f, f.owner, release, done, unroled).andExpect(status().isOk());
		signOff(f, f.owner, release, false).andExpect(status().isOk());
		String message = "This task is in signed-off release v1. Report a defect instead.";

		mvc.perform(post(ORGS + "/" + f.org + "/tasks/" + done + "/reopen").with(as(f.owner))
			.contentType(MediaType.APPLICATION_JSON)
			.content("{\"version\":0}"))
			.andExpect(status().isConflict())
			.andExpect(jsonPath("$.detail").value(message));
		mvc.perform(patch(ORGS + "/" + f.org + "/tasks/" + unroled).with(as(f.owner))
			.contentType(MediaType.APPLICATION_JSON)
			.content("{\"status\":\"TODO\",\"version\":0}"))
			.andExpect(status().isConflict())
			.andExpect(jsonPath("$.detail").value(message));
		mvc.perform(delete(ORGS + "/" + f.org + "/tasks/" + done).with(as(f.owner)))
			.andExpect(status().isConflict())
			.andExpect(jsonPath("$.detail").value(message));
	}

	@Test
	void aDefectFromAReleasedTaskRecordsTheRelease() throws Exception {
		Fixture f = fixture();
		UUID done = seedTask(f, "Add login", "DONE");
		UUID release = release(f, "v1");
		items(f, f.owner, release, done).andExpect(status().isOk());
		signOff(f, f.owner, release, false).andExpect(status().isOk());

		mvc.perform(post(ORGS + "/" + f.org + "/tasks/" + done + "/defects").with(as(f.member))
			.contentType(MediaType.APPLICATION_JSON)
			.content("{\"severity\":\"HIGH\"}"))
			.andExpect(status().isCreated())
			.andExpect(jsonPath("$.foundInReleaseId").value(release.toString()));
		mvc.perform(post(ORGS + "/" + f.org + "/projects/" + f.project + "/tasks").with(as(f.member))
			.contentType(MediaType.APPLICATION_JSON)
			.content("{\"title\":\"Bug\",\"type\":\"DEFECT\",\"severity\":\"LOW\",\"responsibleJobRoleId\":\"" + f.role
					+ "\",\"defectOfTaskId\":\"" + done + "\"}"))
			.andExpect(status().isCreated())
			.andExpect(jsonPath("$.foundInReleaseId").value(release.toString()));
	}

	@Test
	void anotherOrganizationSeesNothing() throws Exception {
		Fixture f = fixture();
		Fixture other = fixture();
		UUID release = release(f, "v1");
		mvc.perform(get(ORGS + "/" + other.org + "/releases/" + release).with(as(other.owner)))
			.andExpect(status().isNotFound());
		mvc.perform(get(ORGS + "/" + other.org + "/projects/" + f.project + "/releases").with(as(other.owner)))
			.andExpect(status().isNotFound());
		mvc.perform(get(url(f, release)).with(as(other.owner))).andExpect(status().isNotFound());
	}

	private ResultActions create(Fixture f, UUID user, String name) throws Exception {
		return mvc.perform(post(ORGS + "/" + f.org + "/projects/" + f.project + "/releases").with(as(user))
			.contentType(MediaType.APPLICATION_JSON)
			.content("{\"name\":\"" + name + "\"}"));
	}

	private UUID release(Fixture f, String name) throws Exception {
		return UUID.fromString(JsonPath.read(create(f, f.owner, name).andExpect(status().isCreated())
			.andReturn().getResponse().getContentAsString(), "$.id"));
	}

	private ResultActions items(Fixture f, UUID user, UUID release, UUID... tasks) throws Exception {
		String ids = java.util.Arrays.stream(tasks).map(id -> "\"" + id + "\"")
			.collect(java.util.stream.Collectors.joining(","));
		return mvc.perform(put(url(f, release) + "/items").with(as(user))
			.contentType(MediaType.APPLICATION_JSON)
			.content("{\"taskIds\":[" + ids + "],\"version\":" + version(release) + "}"));
	}

	private ResultActions edit(Fixture f, UUID user, UUID release, String body) throws Exception {
		return mvc.perform(patch(url(f, release)).with(as(user))
			.contentType(MediaType.APPLICATION_JSON)
			.content(body.contains("%d") ? body.replace("%d", String.valueOf(version(release))) : body));
	}

	private ResultActions signOff(Fixture f, UUID user, UUID release, boolean confirm) throws Exception {
		return mvc.perform(post(url(f, release) + "/sign-off").with(as(user))
			.contentType(MediaType.APPLICATION_JSON)
			.content("{\"confirmOpenDefects\":" + confirm + ",\"version\":" + version(release) + "}"));
	}

	private ResultActions available(Fixture f) throws Exception {
		return mvc.perform(get(ORGS + "/" + f.org + "/projects/" + f.project + "/releases/available-items")
			.with(as(f.owner))).andExpect(status().isOk());
	}

	private static String url(Fixture f, UUID release) {
		return ORGS + "/" + f.org + "/releases/" + release;
	}

	private static long version(UUID release) throws Exception {
		return countRows("SELECT version FROM brain.releases WHERE id = ?", release);
	}

	private record Fixture(UUID owner, UUID admin, UUID member, UUID org, UUID project, UUID role) {
	}

	private static Fixture fixture() throws Exception {
		UUID owner = seedProfile();
		UUID org = seedOrg(owner);
		return new Fixture(owner, seedMember(org, "ADMIN"), seedMember(org, "MEMBER"), org,
				seedProject(org, owner, "ACTIVE"), seedJobRole(org, "Backend", true));
	}

	private static UUID seedTask(Fixture f, String title, String status) throws Exception {
		return seedTask(f.org, f.project, f.role, f.owner, title, status);
	}

	private static UUID seedTask(UUID org, UUID project, UUID role, UUID owner, String title, String status)
			throws Exception {
		UUID id = UUID.randomUUID();
		execute("INSERT INTO brain.tasks (id, organization_id, project_id, title, status, created_by, "
				+ "responsible_job_role_id) VALUES (?, ?, ?, ?, ?, ?, CAST(? AS uuid))", id, org, project, title, status,
				owner, role == null ? null : role.toString());
		return id;
	}

	private static UUID seedDefect(Fixture f, String title, String severity, String status) throws Exception {
		UUID id = UUID.randomUUID();
		execute("INSERT INTO brain.tasks (id, organization_id, project_id, title, status, created_by, "
				+ "responsible_job_role_id, task_type, severity) VALUES (?, ?, ?, ?, ?, ?, ?, 'DEFECT', ?)", id, f.org,
				f.project, title, status, f.owner, f.role, severity);
		if ("DONE".equals(status)) {
			seedRound(f, id, 1, "PASSED", null);
		}
		return id;
	}

	private static void seedContract(Fixture f, UUID task, String kind) throws Exception {
		execute("INSERT INTO brain.task_contracts (id, organization_id, project_id, task_id, version, goal, "
				+ "acceptance_criteria, output_kind, checks, created_by) VALUES (?, ?, ?, ?, 1, 'Goal', "
				+ "'[\"Works\"]'::jsonb, ?, ARRAY[]::text[], ?)", UUID.randomUUID(), f.org, f.project, task, kind, f.owner);
	}

	private static void seedRound(Fixture f, UUID task, int number, String status, String sha) throws Exception {
		execute("INSERT INTO brain.test_rounds (id, organization_id, project_id, task_id, round_number, status, "
				+ "tested_sha) VALUES (?, ?, ?, ?, ?, ?, CAST(? AS text))", UUID.randomUUID(), f.org, f.project, task, number,
				status, sha);
	}

	private static UUID seedRepository(Fixture f) throws Exception {
		UUID repo = UUID.randomUUID();
		execute("INSERT INTO brain.project_repositories (id, organization_id, project_id, github_owner, github_repo, "
				+ "github_repo_id, installation_id, default_branch, linked_by) VALUES (?, ?, ?, 'acme', 'shop', 42, 7, "
				+ "'main', ?)", repo, f.org, f.project, f.owner);
		return repo;
	}

}
