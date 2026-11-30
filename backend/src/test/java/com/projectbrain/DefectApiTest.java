package com.projectbrain;

import static org.assertj.core.api.Assertions.assertThat;
import static org.hamcrest.Matchers.hasSize;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.get;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.patch;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.post;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.jsonPath;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.status;

import java.util.UUID;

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
class DefectApiTest extends TeamApiTestBase {

	private static final String LINK_ERROR = "A defect can only be linked to a Done task in the same project.";

	@Autowired
	private MockMvc mvc;

	@Test
	void reportingFromADoneTaskCopiesProjectAndJobRole() throws Exception {
		Fixture f = fixture();
		UUID source = seedTask(f, "Checkout page", "DONE");

		report(f.owner, f.org, source, """
				{"severity":"HIGH","stepsToReproduce":"1. Pay","expectedResult":"Receipt","actualResult":"Error"}
				""")
			.andExpect(status().isCreated())
			.andExpect(jsonPath("$.type").value("DEFECT"))
			.andExpect(jsonPath("$.status").value("BACKLOG"))
			.andExpect(jsonPath("$.title").value("Defect: Checkout page"))
			.andExpect(jsonPath("$.projectId").value(f.project.toString()))
			.andExpect(jsonPath("$.responsibleJobRoleId").value(f.role.toString()))
			.andExpect(jsonPath("$.severity").value("HIGH"))
			.andExpect(jsonPath("$.defectOfTaskId").value(source.toString()))
			.andExpect(jsonPath("$.stepsToReproduce").value("1. Pay"))
			.andExpect(jsonPath("$.actualResult").value("Error"))
			.andExpect(jsonPath("$.foundInReleaseId").doesNotExist());

		assertThat(countRows("SELECT count(*) FROM brain.audit_events WHERE organization_id = ? "
				+ "AND action = 'DEFECT_REPORTED' AND metadata::text NOT LIKE '%Pay%'", f.org)).isEqualTo(1);
	}

	@Test
	void aDefectCanOnlyComeFromADoneTaskInTheSameProject() throws Exception {
		Fixture f = fixture();
		UUID open = seedTask(f, "Open work", "IN_PROGRESS");
		report(f.owner, f.org, open, "{\"severity\":\"LOW\"}")
			.andExpect(status().isUnprocessableContent())
			.andExpect(jsonPath("$.detail").value(LINK_ERROR));

		UUID otherProject = seedProject(f.org, f.owner, "ACTIVE");
		UUID foreign = seedTask(f.org, otherProject, f.role, f.owner, "Elsewhere", "DONE");
		create(f.owner, f.org, f.project, "{\"title\":\"Bug\",\"type\":\"DEFECT\",\"severity\":\"LOW\","
				+ "\"responsibleJobRoleId\":\"" + f.role + "\",\"defectOfTaskId\":\"" + foreign + "\"}")
			.andExpect(status().isUnprocessableContent())
			.andExpect(jsonPath("$.detail").value(LINK_ERROR));
	}

	@Test
	void defectsNeedASeverityAndPlainTasksRefuseOne() throws Exception {
		Fixture f = fixture();
		UUID source = seedTask(f, "Done work", "DONE");
		report(f.owner, f.org, source, "{}").andExpect(status().isUnprocessableContent());
		create(f.owner, f.org, f.project, "{\"title\":\"Bug\",\"type\":\"DEFECT\",\"responsibleJobRoleId\":\"" + f.role
				+ "\"}")
			.andExpect(status().isUnprocessableContent());
		create(f.owner, f.org, f.project, "{\"title\":\"Plain\",\"severity\":\"HIGH\",\"responsibleJobRoleId\":\""
				+ f.role + "\"}")
			.andExpect(status().isUnprocessableContent());
		create(f.owner, f.org, f.project, "{\"title\":\"Plain\",\"stepsToReproduce\":\"x\",\"responsibleJobRoleId\":\""
				+ f.role + "\"}")
			.andExpect(status().isUnprocessableContent());
		create(f.owner, f.org, f.project, "{\"title\":\"Standalone bug\",\"type\":\"DEFECT\",\"severity\":\"MEDIUM\","
				+ "\"responsibleJobRoleId\":\"" + f.role + "\"}")
			.andExpect(status().isCreated())
			.andExpect(jsonPath("$.type").value("DEFECT"))
			.andExpect(jsonPath("$.testingMode").value("DEFAULT"));
	}

	@Test
	void aTasksTypeCannotChange() throws Exception {
		Fixture f = fixture();
		UUID task = seedTask(f, "Plain", "TODO");
		mvc.perform(patch(ORGS + "/" + f.org + "/tasks/" + task).with(as(f.owner))
			.contentType(MediaType.APPLICATION_JSON)
			.content("{\"type\":\"DEFECT\",\"version\":0}"))
			.andExpect(status().isUnprocessableContent())
			.andExpect(jsonPath("$.detail").value("A task's type cannot be changed."));
	}

	@Test
	void defectFieldsCanBeEdited() throws Exception {
		Fixture f = fixture();
		UUID source = seedTask(f, "Done work", "DONE");
		String id = com.jayway.jsonpath.JsonPath.read(report(f.owner, f.org, source, "{\"severity\":\"LOW\"}")
			.andReturn().getResponse().getContentAsString(), "$.id");
		mvc.perform(patch(ORGS + "/" + f.org + "/tasks/" + id).with(as(f.owner))
			.contentType(MediaType.APPLICATION_JSON)
			.content("{\"severity\":\"CRITICAL\",\"actualResult\":\"Crash\",\"version\":0}"))
			.andExpect(status().isOk())
			.andExpect(jsonPath("$.severity").value("CRITICAL"))
			.andExpect(jsonPath("$.actualResult").value("Crash"));
		mvc.perform(patch(ORGS + "/" + f.org + "/tasks/" + id).with(as(f.owner))
			.contentType(MediaType.APPLICATION_JSON)
			.content("{\"severity\":null,\"version\":1}"))
			.andExpect(status().isUnprocessableContent());
	}

	@Test
	void defectListsFilterAndSortOpenSevereFirst() throws Exception {
		Fixture f = fixture();
		UUID source = seedTask(f, "Source", "DONE");
		seedDefect(f, source, "Low open", "LOW", "TODO");
		seedDefect(f, source, "Critical open", "CRITICAL", "BACKLOG");
		seedDefect(f, source, "Critical closed", "CRITICAL", "DONE");
		seedDefect(f, null, "High open", "HIGH", "IN_PROGRESS");

		mvc.perform(get(ORGS + "/" + f.org + "/projects/" + f.project + "/tasks?type=DEFECT").with(as(f.owner)))
			.andExpect(status().isOk())
			.andExpect(jsonPath("$.items", hasSize(4)))
			.andExpect(jsonPath("$.items[0].title").value("Critical open"))
			.andExpect(jsonPath("$.items[1].title").value("High open"))
			.andExpect(jsonPath("$.items[2].title").value("Low open"))
			.andExpect(jsonPath("$.items[3].title").value("Critical closed"));
		mvc.perform(get(ORGS + "/" + f.org + "/projects/" + f.project + "/tasks?type=DEFECT&open=true&severity=CRITICAL")
			.with(as(f.owner)))
			.andExpect(jsonPath("$.items", hasSize(1)))
			.andExpect(jsonPath("$.items[0].title").value("Critical open"));
		mvc.perform(get(ORGS + "/" + f.org + "/projects/" + f.project + "/tasks?type=TASK").with(as(f.owner)))
			.andExpect(jsonPath("$.items", hasSize(1)));
		mvc.perform(get(ORGS + "/" + f.org + "/tasks/" + source + "/defects").with(as(f.owner)))
			.andExpect(status().isOk())
			.andExpect(jsonPath("$", hasSize(3)))
			.andExpect(jsonPath("$[0].title").value("Critical open"));
	}

	@Test
	void anotherOrganizationCannotReportOrList() throws Exception {
		Fixture f = fixture();
		Fixture other = fixture();
		UUID source = seedTask(f, "Done work", "DONE");
		report(other.owner, other.org, source, "{\"severity\":\"LOW\"}").andExpect(status().isNotFound());
		mvc.perform(get(ORGS + "/" + other.org + "/tasks/" + source + "/defects").with(as(other.owner)))
			.andExpect(status().isNotFound());
	}

	@Test
	void viewersCannotReport() throws Exception {
		Fixture f = fixture();
		UUID viewer = seedMember(f.org, "VIEWER");
		UUID source = seedTask(f, "Done work", "DONE");
		report(viewer, f.org, source, "{\"severity\":\"LOW\"}").andExpect(status().isForbidden());
	}

	private ResultActions report(UUID user, UUID org, UUID task, String body) throws Exception {
		return mvc.perform(post(ORGS + "/" + org + "/tasks/" + task + "/defects").with(as(user))
			.contentType(MediaType.APPLICATION_JSON)
			.content(body));
	}

	private ResultActions create(UUID user, UUID org, UUID project, String body) throws Exception {
		return mvc.perform(post(ORGS + "/" + org + "/projects/" + project + "/tasks").with(as(user))
			.contentType(MediaType.APPLICATION_JSON)
			.content(body));
	}

	private record Fixture(UUID owner, UUID org, UUID project, UUID role) {
	}

	private static Fixture fixture() throws Exception {
		UUID owner = seedProfile();
		UUID org = seedOrg(owner);
		UUID project = seedProject(org, owner, "ACTIVE");
		UUID role = seedJobRole(org, "Backend", true);
		return new Fixture(owner, org, project, role);
	}

	private static UUID seedTask(Fixture f, String title, String status) throws Exception {
		return seedTask(f.org, f.project, f.role, f.owner, title, status);
	}

	private static UUID seedTask(UUID org, UUID project, UUID role, UUID owner, String title, String status)
			throws Exception {
		UUID id = UUID.randomUUID();
		execute("""
				INSERT INTO brain.tasks (id, organization_id, project_id, title, status, created_by, responsible_job_role_id)
				VALUES (?, ?, ?, ?, ?, ?, ?)
				""", id, org, project, title, status, owner, role);
		return id;
	}

	private static void seedDefect(Fixture f, UUID source, String title, String severity, String status)
			throws Exception {
		execute("""
				INSERT INTO brain.tasks (id, organization_id, project_id, title, status, created_by, responsible_job_role_id,
				    task_type, severity, defect_of_task_id)
				VALUES (?, ?, ?, ?, ?, ?, ?, 'DEFECT', ?, ?)
				""", UUID.randomUUID(), f.org, f.project, title, status, f.owner, f.role, severity, source);
	}

}
