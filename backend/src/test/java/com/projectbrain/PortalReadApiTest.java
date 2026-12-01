package com.projectbrain;

import static org.hamcrest.Matchers.hasSize;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.jsonPath;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.status;

import java.util.UUID;

import com.projectbrain.support.CrmApiTestBase;
import org.junit.jupiter.api.Test;

class PortalReadApiTest extends CrmApiTestBase {

	private static String portal(UUID client, String rest) {
		return "/api/v1/portal/clients/" + client + rest;
	}

	@Test
	void aContactSeesTheirClientsLinkedProjects() throws Exception {
		Org o = org();
		UUID acme = seedClient(o, "Acme");
		UUID linked = seedProject(o.id(), o.owner(), "ACTIVE");
		UUID unlinked = seedProject(o.id(), o.owner(), "ACTIVE");
		linkProject(o, acme, linked);
		UUID asha = seedPortalUser(o, acme, "Asha");

		get(asha, portal(acme, "/projects")).andExpect(status().isOk())
			.andExpect(jsonPath("$", hasSize(1)))
			.andExpect(jsonPath("$[0].projectId").value(linked.toString()))
			.andExpect(jsonPath("$[0].storiesTotal").value(0))
			.andExpect(jsonPath("$[0].storiesDone").value(0));
		get(asha, portal(acme, "/projects/" + unlinked)).andExpect(status().isNotFound());

		execute("DELETE FROM brain.client_projects WHERE project_id = ?", linked);
		get(asha, portal(acme, "/projects")).andExpect(jsonPath("$", hasSize(0)));
		get(asha, portal(acme, "/projects/" + linked)).andExpect(status().isNotFound());
	}

	@Test
	void theProjectPageShowsScopeVersionsAndReleases() throws Exception {
		Org o = org();
		UUID acme = seedClient(o, "Acme");
		UUID project = seedProject(o.id(), o.owner(), "ACTIVE");
		linkProject(o, acme, project);
		seedScope(o, acme, project, 1, "APPROVED", "[{\"id\":\"" + UUID.randomUUID() + "\",\"title\":\"Login\"}]");
		seedScope(o, acme, project, 2, "SENT", "[]");
		seedAcceptance(o, acme, project, seedSignedOffRelease(o, project, "v1"));
		UUID asha = seedPortalUser(o, acme, "Asha");

		get(asha, portal(acme, "/projects/" + project)).andExpect(status().isOk())
			.andExpect(jsonPath("$.project.projectId").value(project.toString()))
			.andExpect(jsonPath("$.scopeVersions", hasSize(2)))
			.andExpect(jsonPath("$.scopeVersions[0].number").value(2))
			.andExpect(jsonPath("$.scopeVersions[0].status").value("SENT"))
			.andExpect(jsonPath("$.scopeVersions[1].decidedByName").value("Asha"))
			.andExpect(jsonPath("$.scopeVersions[1].stories[0].title").value("Login"))
			.andExpect(jsonPath("$.releases", hasSize(1)))
			.andExpect(jsonPath("$.releases[0].releaseName").value("v1"))
			.andExpect(jsonPath("$.releases[0].releaseNotes").value("Release notes"))
			.andExpect(jsonPath("$.releases[0].status").value("PENDING"))
			.andExpect(jsonPath("$.scopeVersions[0].sentBy").doesNotExist())
			.andExpect(jsonPath("$.releases[0].releaseId").doesNotExist());
	}

	@Test
	void oneClientsContactCannotReachAnotherClient() throws Exception {
		Org o = org();
		UUID acme = seedClient(o, "Acme");
		UUID globex = seedClient(o, "Globex");
		UUID globexProject = seedProject(o.id(), o.owner(), "ACTIVE");
		linkProject(o, globex, globexProject);
		UUID asha = seedPortalUser(o, acme, "Asha");

		get(asha, portal(globex, "/projects")).andExpect(status().isNotFound())
			.andExpect(jsonPath("$.detail").value("Not found."));
		get(asha, portal(acme, "/projects/" + globexProject)).andExpect(status().isNotFound());
		get(o.owner(), portal(acme, "/projects")).andExpect(status().isNotFound());
	}

}
