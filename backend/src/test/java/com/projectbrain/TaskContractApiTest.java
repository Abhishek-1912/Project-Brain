package com.projectbrain;

import static org.assertj.core.api.Assertions.assertThat;
import static org.hamcrest.Matchers.contains;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.get;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.post;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.put;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.jsonPath;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.status;

import java.util.List;
import java.util.UUID;
import java.util.stream.Collectors;
import java.util.stream.IntStream;

import com.jayway.jsonpath.JsonPath;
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
@TestPropertySource(properties = { "SUPABASE_URL=http://127.0.0.1:1", "APP_CORS_ALLOWED_ORIGINS=http://localhost:5173" })
class TaskContractApiTest extends TeamApiTestBase {

	@Autowired
	private MockMvc mvc;

	@Test
	void taskMadeFromAStoryStartsWithAContract() throws Exception {
		Fixture f = fixture();
		approvedArchitecture(f);
		UUID story = story(f, f.project, "APPROVED", f.backend);

		UUID task = convert(f);

		contract(f, f.viewer, task).andExpect(status().isOk())
			.andExpect(jsonPath("$.taskId").value(task.toString()))
			.andExpect(jsonPath("$.version").value(1))
			.andExpect(jsonPath("$.goal").value("Book a table"))
			.andExpect(jsonPath("$.acceptanceCriteria", contains("Booking is saved", "Guest sees a number")))
			.andExpect(jsonPath("$.inputs.storyIds", contains(story.toString())))
			.andExpect(jsonPath("$.inputs.architectureSections", contains("overview", "data-model", "api-design")))
			.andExpect(jsonPath("$.inputs.noteIds.length()").value(0))
			.andExpect(jsonPath("$.inputs.searches.length()").value(0))
			// The Backend agent's output kind, because that role approves it.
			.andExpect(jsonPath("$.outputKind").value("DRAFT_CODE"))
			.andExpect(jsonPath("$.checks", contains("CRITERIA_ANSWERED", "SCHEMA_VALID", "REQUIRED_SECTIONS",
					"SIZE_LIMITS", "SAFE_PATHS")))
			.andExpect(jsonPath("$.createdBy").value(f.owner.toString()));
		assertThat(audits(f, "TASK_CONTRACT_SAVED")).isEqualTo(1);
	}

	@Test
	void withALinkedRepositoryAStoryTaskDeliversAPullRequest() throws Exception {
		Fixture f = fixture();
		linkRepository(f);
		story(f, f.project, "APPROVED", f.backend);

		UUID task = convert(f);

		contract(f, f.owner, task).andExpect(jsonPath("$.outputKind").value("CODE_CHANGE"))
			.andExpect(jsonPath("$.checks.length()").value(0));
	}

	@Test
	void codeChangeNeedsALinkedRepository() throws Exception {
		Fixture f = fixture();
		UUID task = convertedTask(f);
		String body = "{\"goal\":\"Add login\",\"acceptanceCriteria\":[\"Works\"],\"outputKind\":\"CODE_CHANGE\"}";

		save(f, f.owner, task, body).andExpect(status().isUnprocessableContent())
			.andExpect(jsonPath("$.detail").value("Link a GitHub repository to this project before choosing Code change."));
		linkRepository(f);
		save(f, f.owner, task, body).andExpect(status().isCreated())
			.andExpect(jsonPath("$.outputKind").value("CODE_CHANGE"));
	}

	@Test
	void withoutAnArchitectureOrAnAgentTheTaskIsStillCreated() throws Exception {
		Fixture f = fixture();
		UUID writer = seedJobRole(f.org, "Writer", true);
		story(f, f.project, "APPROVED", writer);

		UUID task = convert(f);

		contract(f, f.owner, task)
			.andExpect(jsonPath("$.inputs.architectureSections.length()").value(0))
			.andExpect(jsonPath("$.outputKind").value("DOCUMENT"))
			.andExpect(jsonPath("$.checks", contains("CRITERIA_ANSWERED", "SCHEMA_VALID", "REQUIRED_SECTIONS",
					"SIZE_LIMITS")));
	}

	@Test
	void savingMakesANewVersionAndKeepsTheOldOne() throws Exception {
		Fixture f = fixture();
		UUID task = task(f);
		contract(f, f.owner, task).andExpect(status().isNotFound());
		versions(f, f.owner, task).andExpect(status().isOk()).andExpect(jsonPath("$.length()").value(0));

		save(f, f.member, task, body("First goal", f))
			.andExpect(status().isCreated())
			.andExpect(jsonPath("$.version").value(1))
			.andExpect(jsonPath("$.createdBy").value(f.member.toString()));
		save(f, f.owner, task, """
				{"goal":"  Second goal  ","acceptanceCriteria":[" One ","Two"],"outputKind":"PLAN"}
				""")
			.andExpect(status().isCreated())
			.andExpect(jsonPath("$.version").value(2))
			.andExpect(jsonPath("$.goal").value("Second goal"))
			.andExpect(jsonPath("$.acceptanceCriteria", contains("One", "Two")))
			.andExpect(jsonPath("$.inputs.storyIds.length()").value(0))
			.andExpect(jsonPath("$.inputs.searches.length()").value(0));

		contract(f, f.owner, task).andExpect(jsonPath("$.version").value(2));
		versions(f, f.viewer, task).andExpect(jsonPath("$.length()").value(2))
			.andExpect(jsonPath("$[0].version").value(2))
			.andExpect(jsonPath("$[1].goal").value("First goal"))
			.andExpect(jsonPath("$[1].outputKind").value("DRAFT_CODE"));
	}

	@Test
	void linksToThisProjectsStoriesAndNotesAreKept() throws Exception {
		Fixture f = fixture();
		UUID task = task(f);
		UUID story = story(f, f.project, "APPROVED", f.backend);
		UUID converted = story(f, f.project, "CONVERTED", f.backend);
		UUID note = note(f, f.project);

		save(f, f.owner, task, """
				{"goal":"Goal","acceptanceCriteria":["Works"],"outputKind":"DRAFT_CODE",
				 "inputs":{"storyIds":["%s","%s"],"architectureSections":["data-model"],"noteIds":["%s"],
				           "searches":["booking rules"]}}
				""".formatted(story, converted, note))
			.andExpect(status().isCreated())
			.andExpect(jsonPath("$.inputs.storyIds", contains(story.toString(), converted.toString())))
			.andExpect(jsonPath("$.inputs.architectureSections", contains("data-model")))
			.andExpect(jsonPath("$.inputs.noteIds", contains(note.toString())))
			.andExpect(jsonPath("$.inputs.searches", contains("booking rules")));
	}

	@Test
	void viewerCannotSave() throws Exception {
		Fixture f = fixture();
		UUID task = task(f);

		save(f, f.viewer, task, body("Goal", f)).andExpect(status().isForbidden());
		contract(f, f.owner, task).andExpect(status().isNotFound());
	}

	@Test
	void limitsAndForeignLinksAreRefused() throws Exception {
		Fixture f = fixture();
		UUID task = task(f);
		UUID otherProject = seedProject(f.org, f.owner, "ACTIVE");
		UUID foreignStory = story(f, otherProject, "APPROVED", f.backend);
		UUID draftStory = story(f, f.project, "DRAFT", f.backend);
		UUID foreignNote = note(f, otherProject);
		String good = "{\"goal\":\"Goal\",\"acceptanceCriteria\":[\"Works\"],\"outputKind\":\"PLAN\",\"inputs\":%s}";

		for (String bad : List.of(
				"{\"goal\":\"  \",\"acceptanceCriteria\":[\"Works\"],\"outputKind\":\"PLAN\"}",
				"{\"goal\":\"" + "g".repeat(2001) + "\",\"acceptanceCriteria\":[\"Works\"],\"outputKind\":\"PLAN\"}",
				"{\"goal\":\"Goal\",\"acceptanceCriteria\":[],\"outputKind\":\"PLAN\"}",
				"{\"goal\":\"Goal\",\"acceptanceCriteria\":[" + strings(21, "c") + "],\"outputKind\":\"PLAN\"}",
				"{\"goal\":\"Goal\",\"acceptanceCriteria\":[\"" + "c".repeat(1001) + "\"],\"outputKind\":\"PLAN\"}",
				"{\"goal\":\"Goal\",\"acceptanceCriteria\":[\" \"],\"outputKind\":\"PLAN\"}",
				"{\"goal\":\"Goal\",\"acceptanceCriteria\":[\"Works\"],\"outputKind\":\"PULL_REQUEST\"}",
				good.formatted("{\"architectureSections\":[\"deployment\"]}"),
				good.formatted("{\"searches\":[" + strings(6, "s") + "]}"),
				good.formatted("{\"searches\":[\"" + "s".repeat(201) + "\"]}"),
				good.formatted("{\"storyIds\":[" + ids(21) + "]}"),
				good.formatted("{\"noteIds\":[" + ids(21) + "]}"),
				good.formatted("{\"storyIds\":[\"" + foreignStory + "\"]}"),
				good.formatted("{\"storyIds\":[\"" + draftStory + "\"]}"),
				good.formatted("{\"noteIds\":[\"" + foreignNote + "\"]}"),
				good.formatted("{\"noteIds\":[\"" + UUID.randomUUID() + "\"]}"))) {
			save(f, f.owner, task, bad).andExpect(status().isUnprocessableContent());
		}
		contract(f, f.owner, task).andExpect(status().isNotFound());
	}

	@Test
	void archivedProjectCannotSave() throws Exception {
		Fixture f = fixture();
		UUID task = task(f);
		execute("UPDATE brain.projects SET status = 'ARCHIVED' WHERE id = ?", f.project);

		save(f, f.owner, task, body("Goal", f)).andExpect(status().isConflict());
	}

	@Test
	void auditHasNoContractText() throws Exception {
		Fixture f = fixture();
		UUID task = task(f);

		save(f, f.owner, task, body("SECRET-GOAL", f).replace("Works", "SECRET-CRITERION"))
			.andExpect(status().isCreated());

		assertThat(audits(f, "TASK_CONTRACT_SAVED")).isEqualTo(1);
		assertThat(countRows(
				"SELECT count(*) FROM brain.audit_events WHERE organization_id = ? AND metadata::text LIKE '%SECRET%'",
				f.org)).isZero();
	}

	@Test
	void anotherOrganizationGets404() throws Exception {
		Fixture f = fixture();
		Fixture other = fixture();
		UUID task = task(f);
		save(f, f.owner, task, body("Goal", f));

		contract(other, other.owner, task).andExpect(status().isNotFound());
		versions(other, other.owner, task).andExpect(status().isNotFound());
		save(other, other.owner, task, body("Goal", other)).andExpect(status().isNotFound());
		contract(f, other.owner, task).andExpect(status().isNotFound());
	}

	private record Fixture(UUID owner, UUID org, UUID member, UUID viewer, UUID project, UUID backend) {
	}

	/** Created through the API, so the organization has its standard agents. */
	private Fixture fixture() throws Exception {
		UUID owner = seedProfile();
		String body = mvc.perform(post(ORGS).with(as(owner))
			.contentType(MediaType.APPLICATION_JSON)
			.content("{\"name\":\"Contracts\",\"slug\":\"contracts-" + UUID.randomUUID() + "\"}"))
			.andExpect(status().isCreated())
			.andReturn().getResponse().getContentAsString();
		UUID org = UUID.fromString(JsonPath.read(body, "$.id"));
		return new Fixture(owner, org, seedMember(org, "MEMBER"), seedMember(org, "VIEWER"),
				seedProject(org, owner, "ACTIVE"), backendRole(org));
	}

	private static String body(String goal, Fixture f) {
		return "{\"goal\":\"" + goal + "\",\"acceptanceCriteria\":[\"Works\"],\"outputKind\":\"DRAFT_CODE\"}";
	}

	private static String strings(int count, String text) {
		return IntStream.range(0, count).mapToObj(i -> "\"" + text + i + "\"").collect(Collectors.joining(","));
	}

	private static String ids(int count) {
		return IntStream.range(0, count)
			.mapToObj(i -> "\"" + UUID.randomUUID() + "\"")
			.collect(Collectors.joining(","));
	}

	private UUID convert(Fixture f) throws Exception {
		String body = mvc.perform(post(ORGS + "/" + f.org + "/requirements/" + document(f, f.project) + "/create-tasks")
			.with(as(f.owner)))
			.andReturn().getResponse().getContentAsString();
		return UUID.fromString(JsonPath.read(body, "$.created[0].taskId"));
	}

	private ResultActions contract(Fixture f, UUID user, UUID task) throws Exception {
		return mvc.perform(get(ORGS + "/" + f.org + "/tasks/" + task + "/contract").with(as(user)));
	}

	private ResultActions versions(Fixture f, UUID user, UUID task) throws Exception {
		return mvc.perform(get(ORGS + "/" + f.org + "/tasks/" + task + "/contract/versions").with(as(user)));
	}

	private ResultActions save(Fixture f, UUID user, UUID task, String body) throws Exception {
		return mvc.perform(put(ORGS + "/" + f.org + "/tasks/" + task + "/contract").with(as(user))
			.contentType(MediaType.APPLICATION_JSON)
			.content(body));
	}

	private static long audits(Fixture f, String action) throws Exception {
		return countRows("SELECT count(*) FROM brain.audit_events WHERE organization_id = ? AND action = ?", f.org,
				action);
	}

	private static UUID task(Fixture f) throws Exception {
		UUID task = UUID.randomUUID();
		execute("""
				INSERT INTO brain.tasks (id, organization_id, project_id, title, status, created_by, responsible_job_role_id)
				VALUES (?, ?, ?, 'Task', 'TODO', ?, ?)
				""", task, f.org, f.project, f.owner, f.backend);
		return task;
	}

	/** One requirement document per project, with its analysis. */
	private static UUID document(Fixture f, UUID project) throws Exception {
		UUID existing = id("SELECT id FROM brain.requirement_documents WHERE project_id = ?", project);
		if (existing != null) {
			return existing;
		}
		UUID document = UUID.randomUUID();
		execute("""
				INSERT INTO brain.requirement_documents
				    (id, organization_id, project_id, name, media_type, size_bytes, sha256, extracted_text,
				     dummy_data_confirmed, uploaded_by)
				VALUES (?, ?, ?, 'dummy.md', 'text/markdown', 23, ?, 'Users can book a table.', true, ?)
				""", document, f.org, project, "a".repeat(64), f.owner);
		UUID run = UUID.randomUUID();
		execute("""
				INSERT INTO brain.ai_runs (id, organization_id, project_id, document_id, run_type, status, requested_by)
				VALUES (?, ?, ?, ?, 'ANALYSIS', 'SUCCEEDED', ?)
				""", run, f.org, project, document, f.owner);
		execute("""
				INSERT INTO brain.requirement_analyses
				    (id, organization_id, document_id, analysis_version, ai_run_id, result, created_by)
				VALUES (?, ?, ?, 1, ?, '{}'::jsonb, ?)
				""", UUID.randomUUID(), f.org, document, run, f.owner);
		return document;
	}

	private static UUID story(Fixture f, UUID project, String status, UUID role) throws Exception {
		UUID document = document(f, project);
		UUID story = UUID.randomUUID();
		execute("""
				INSERT INTO brain.story_drafts
				    (id, organization_id, project_id, document_id, analysis_id, title, as_a, i_want, so_that,
				     acceptance_criteria, priority, job_role_id, status, generated_by)
				SELECT ?, ?, ?, ?, a.id, 'Book a table', 'diner', 'to book', 'I get a seat',
				    '["Booking is saved","Guest sees a number"]'::jsonb, 'HIGH', ?, ?, ?
				FROM brain.requirement_analyses a WHERE a.document_id = ?
				""", story, f.org, project, document, role, status, f.owner, document);
		return story;
	}

	private static UUID note(Fixture f, UUID project) throws Exception {
		UUID note = UUID.randomUUID();
		execute("""
				INSERT INTO brain.knowledge_notes (id, organization_id, project_id, title, body, created_by, updated_by)
				VALUES (?, ?, ?, 'Note', 'Body', ?, ?)
				""", note, f.org, project, f.owner, f.owner);
		return note;
	}

	private static void linkRepository(Fixture f) throws Exception {
		execute("""
				INSERT INTO brain.project_repositories (id, organization_id, project_id, github_owner, github_repo,
				    github_repo_id, installation_id, default_branch, linked_by)
				VALUES (?, ?, ?, 'acme', 'shop', 42, 7, 'main', ?)
				""", UUID.randomUUID(), f.org, f.project, f.owner);
	}

	private UUID convertedTask(Fixture f) throws Exception {
		story(f, f.project, "APPROVED", f.backend);
		return convert(f);
	}

	private static void approvedArchitecture(Fixture f) throws Exception {
		UUID run = UUID.randomUUID();
		execute("""
				INSERT INTO brain.ai_runs (id, organization_id, project_id, run_type, status, requested_by)
				VALUES (?, ?, ?, 'ARCHITECTURE', 'SUCCEEDED', ?)
				""", run, f.org, f.project, f.owner);
		execute("""
				INSERT INTO brain.architecture_versions (id, organization_id, project_id, version_number, status,
				    ai_run_id, overview, data_model, api_design, story_ids, generated_by)
				VALUES (?, ?, ?, 1, 'APPROVED', ?, '{}'::jsonb, '{}'::jsonb, '{}'::jsonb, '[]'::jsonb, ?)
				""", UUID.randomUUID(), f.org, f.project, run, f.owner);
	}

	private static UUID backendRole(UUID org) throws Exception {
		return id("SELECT id FROM brain.job_roles WHERE organization_id = ? AND name = 'Backend'", org);
	}

	private static UUID id(String sql, UUID param) throws Exception {
		try (var connection = adminConnection(); var statement = connection.prepareStatement(sql)) {
			statement.setObject(1, param);
			try (var result = statement.executeQuery()) {
				return result.next() ? result.getObject(1, UUID.class) : null;
			}
		}
	}

}
