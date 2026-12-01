package com.projectbrain;

import static org.assertj.core.api.Assertions.assertThat;
import static org.hamcrest.Matchers.hasSize;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.jsonPath;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.status;

import java.util.HashMap;
import java.util.Map;
import java.util.UUID;

import com.projectbrain.support.CrmApiTestBase;
import org.junit.jupiter.api.Test;
import org.springframework.test.web.servlet.ResultActions;

class ReleaseAcceptanceApiTest extends CrmApiTestBase {

	@Test
	void theOwnerSendsASignedOffReleaseOnce() throws Exception {
		Org o = org();
		UUID client = seedClient(o, "Acme");
		UUID project = seedProject(o.id(), o.owner(), "ACTIVE");
		linkProject(o, client, project);
		UUID release = seedSignedOffRelease(o, project, "v1");
		String send = o.path("/releases/" + release + "/client-acceptance");

		get(o.viewer(), send).andExpect(status().isNoContent());
		post(o.admin(), send, Map.of()).andExpect(status().isForbidden());
		post(o.owner(), send, Map.of()).andExpect(status().isCreated())
			.andExpect(jsonPath("$.releaseName").value("v1"))
			.andExpect(jsonPath("$.releaseNotes").value("Release notes"))
			.andExpect(jsonPath("$.signedOffAt").isNotEmpty())
			.andExpect(jsonPath("$.status").value("PENDING"));
		post(o.owner(), send, Map.of()).andExpect(status().isConflict())
			.andExpect(jsonPath("$.detail").value("This release was already sent to the client."));
		get(o.viewer(), send).andExpect(status().isOk()).andExpect(jsonPath("$.status").value("PENDING"));
		assertThat(audits(o, "RELEASE_SENT_TO_CLIENT")).isEqualTo(1);

		execute("UPDATE brain.releases SET notes = 'Edited afterwards' WHERE id = ?", release);
		get(o.owner(), send).andExpect(jsonPath("$.releaseNotes").value("Release notes"));
	}

	@Test
	void onlySignedOffReleasesOfLinkedProjectsAreSent() throws Exception {
		Org o = org();
		UUID client = seedClient(o, "Acme");
		UUID project = seedProject(o.id(), o.owner(), "ACTIVE");
		UUID draft = UUID.randomUUID();
		execute("INSERT INTO brain.releases (id, organization_id, project_id, name, status, created_by) "
				+ "VALUES (?, ?, ?, 'draft', 'DRAFT', ?)", draft, o.id(), project, o.owner());
		UUID signed = seedSignedOffRelease(o, project, "v1");

		post(o.owner(), o.path("/releases/" + signed + "/client-acceptance"), Map.of())
			.andExpect(status().isConflict())
			.andExpect(jsonPath("$.detail").value("Link this project to a client first."));
		linkProject(o, client, project);
		post(o.owner(), o.path("/releases/" + draft + "/client-acceptance"), Map.of())
			.andExpect(status().isConflict())
			.andExpect(jsonPath("$.detail").value("Sign off this release first."));
		post(o.owner(), o.path("/releases/" + UUID.randomUUID() + "/client-acceptance"), Map.of())
			.andExpect(status().isNotFound());
	}

	@Test
	void theClientAcceptsOrReportsAProblemOnce() throws Exception {
		Org o = org();
		UUID client = seedClient(o, "Acme");
		UUID project = seedProject(o.id(), o.owner(), "ACTIVE");
		linkProject(o, client, project);
		UUID asha = seedPortalUser(o, client, "Asha");
		String first = idOf(post(o.owner(), o.path("/releases/" + seedSignedOffRelease(o, project, "v1")
				+ "/client-acceptance"), Map.of()));
		String second = idOf(post(o.owner(), o.path("/releases/" + seedSignedOffRelease(o, project, "v2")
				+ "/client-acceptance"), Map.of()));

		decide(asha, client, first, "REPORT_PROBLEM", " ").andExpect(status().isUnprocessableContent())
			.andExpect(jsonPath("$.detail").value("Describe the problem."));
		decide(o.owner(), client, first, "ACCEPT", null).andExpect(status().isNotFound());
		decide(asha, client, first, "ACCEPT", null).andExpect(status().isOk())
			.andExpect(jsonPath("$.status").value("ACCEPTED"))
			.andExpect(jsonPath("$.decidedByName").value("Asha"));
		decide(asha, client, first, "REPORT_PROBLEM", "Late").andExpect(status().isConflict())
			.andExpect(jsonPath("$.detail").value("This release was already decided."));
		decide(asha, client, second, "REPORT_PROBLEM", "Checkout fails on mobile").andExpect(status().isOk())
			.andExpect(jsonPath("$.status").value("PROBLEM_REPORTED"))
			.andExpect(jsonPath("$.decisionComment").value("Checkout fails on mobile"));

		get(asha, "/api/v1/portal/clients/" + client + "/projects/" + project)
			.andExpect(jsonPath("$.releases", hasSize(2)));
		assertThat(audits(o, "RELEASE_ACCEPTED")).isEqualTo(1);
		assertThat(audits(o, "RELEASE_PROBLEM_REPORTED")).isEqualTo(1);
		assertThat(auditsMentioning(o, "Checkout")).isZero();
	}

	private ResultActions decide(UUID person, UUID client, String acceptance, String decision, String comment)
			throws Exception {
		Map<String, Object> body = new HashMap<>();
		body.put("decision", decision);
		body.put("comment", comment);
		return post(person, "/api/v1/portal/clients/" + client + "/release-acceptances/" + acceptance + "/decision",
				body);
	}

}
