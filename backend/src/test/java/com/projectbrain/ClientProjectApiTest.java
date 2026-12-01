package com.projectbrain;

import static org.assertj.core.api.Assertions.assertThat;
import static org.hamcrest.Matchers.hasSize;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.jsonPath;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.status;

import java.util.Map;
import java.util.UUID;

import com.projectbrain.support.CrmApiTestBase;
import org.junit.jupiter.api.Test;

class ClientProjectApiTest extends CrmApiTestBase {

	@Test
	void aProjectIsLinkedToOneClient() throws Exception {
		Org o = org();
		UUID acme = seedClient(o, "Acme");
		UUID globex = seedClient(o, "Globex");
		UUID project = seedProject(o.id(), o.owner(), "ACTIVE");
		post(o.member(), o.path("/clients/" + acme + "/projects"), Map.of("projectId", project))
			.andExpect(status().isForbidden());
		post(o.admin(), o.path("/clients/" + acme + "/projects"), Map.of("projectId", project))
			.andExpect(status().isNoContent());
		post(o.owner(), o.path("/clients/" + globex + "/projects"), Map.of("projectId", project))
			.andExpect(status().isConflict())
			.andExpect(jsonPath("$.detail").value("This project already belongs to client Acme."));
		post(o.owner(), o.path("/clients/" + acme + "/projects"), Map.of("projectId", UUID.randomUUID()))
			.andExpect(status().isNotFound());
		get(o.owner(), o.path("/clients/" + acme)).andExpect(jsonPath("$.projects", hasSize(1)))
			.andExpect(jsonPath("$.projects[0].id").value(project.toString()));
		assertThat(audits(o, "CLIENT_PROJECT_LINKED")).isEqualTo(1);

		delete(o.owner(), o.path("/clients/" + acme + "/projects/" + project)).andExpect(status().isNoContent());
		get(o.owner(), o.path("/clients/" + acme)).andExpect(jsonPath("$.projects", hasSize(0)));
		assertThat(audits(o, "CLIENT_PROJECT_UNLINKED")).isEqualTo(1);
		post(o.owner(), o.path("/clients/" + globex + "/projects"), Map.of("projectId", project))
			.andExpect(status().isNoContent());
	}

	@Test
	void anyMemberSeesOnlyTheClientNameOfAProject() throws Exception {
		Org o = org();
		UUID acme = seedClient(o, "Acme");
		execute("UPDATE brain.clients SET notes = 'Private' WHERE id = ?", acme);
		UUID project = seedProject(o.id(), o.owner(), "ACTIVE");
		get(o.viewer(), o.path("/projects/" + project + "/client")).andExpect(status().isNoContent());
		linkProject(o, acme, project);
		get(o.viewer(), o.path("/projects/" + project + "/client")).andExpect(status().isOk())
			.andExpect(jsonPath("$.name").value("Acme"))
			.andExpect(jsonPath("$.id").value(acme.toString()))
			.andExpect(jsonPath("$.notes").doesNotExist());
		get(o.outsider(), o.path("/projects/" + project + "/client")).andExpect(status().isNotFound());
	}

}
