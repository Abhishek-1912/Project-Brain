package com.projectbrain;

import static org.hamcrest.Matchers.hasSize;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.jsonPath;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.status;

import java.util.UUID;

import com.projectbrain.support.CrmApiTestBase;
import org.junit.jupiter.api.Test;

class ClientDecisionsApiTest extends CrmApiTestBase {

	@Test
	void ownersAndAdminsSeeRecentNegativeClientDecisions() throws Exception {
		Org o = org();
		UUID client = seedClient(o, "Acme");
		UUID project = seedProject(o.id(), o.owner(), "ACTIVE");
		linkProject(o, client, project);
		seedScope(o, client, project, 1, "APPROVED", "[]");
		UUID changes = seedScope(o, client, project, 2, "CHANGES_REQUESTED", "[]");
		execute("UPDATE brain.scope_versions SET decision_comment = 'Secret detail' WHERE id = ?", changes);
		UUID old = seedScope(o, client, project, 3, "CHANGES_REQUESTED", "[]");
		execute("UPDATE brain.scope_versions SET decision_comment = 'Old', decided_at = now() - interval '31 days' "
				+ "WHERE id = ?", old);
		UUID accepted = seedAcceptance(o, client, project, seedSignedOffRelease(o, project, "v1"));
		execute("UPDATE brain.release_acceptances SET status = 'ACCEPTED', decided_at = now() WHERE id = ?", accepted);
		UUID problem = seedAcceptance(o, client, project, seedSignedOffRelease(o, project, "v2"));
		execute("UPDATE brain.release_acceptances SET status = 'PROBLEM_REPORTED', decided_at = now() + interval "
				+ "'1 second', decision_comment = 'Broken' WHERE id = ?", problem);

		get(o.member(), o.path("/client-decisions")).andExpect(status().isForbidden());
		get(o.admin(), o.path("/client-decisions")).andExpect(status().isOk())
			.andExpect(jsonPath("$", hasSize(2)))
			.andExpect(jsonPath("$[0].type").value("RELEASE_PROBLEM"))
			.andExpect(jsonPath("$[0].title").value("v1"))
			.andExpect(jsonPath("$[0].clientName").value("Acme"))
			.andExpect(jsonPath("$[0].projectId").value(project.toString()))
			.andExpect(jsonPath("$[1].type").value("SCOPE_CHANGES"))
			.andExpect(jsonPath("$[1].title").value("Scope version 2"))
			.andExpect(jsonPath("$[1].decisionComment").doesNotExist());
	}

}
