package com.projectbrain;

import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.get;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.put;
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

/** A server without GitHub App settings. */
@SpringBootTest
@AutoConfigureMockMvc
@TestPropertySource(properties = { "SUPABASE_URL=http://127.0.0.1:1", "APP_CORS_ALLOWED_ORIGINS=http://localhost:5173",
		"projectbrain.github.app-id=", "projectbrain.github.private-key=" })
class RepositoryUnconfiguredApiTest extends TeamApiTestBase {

	@Autowired
	private MockMvc mvc;

	@Test
	void linkingSaysGitHubIsNotSetUp() throws Exception {
		UUID owner = seedProfile();
		UUID org = seedOrg(owner);
		UUID project = seedProject(org, owner, "ACTIVE");
		String url = ORGS + "/" + org + "/projects/" + project + "/repository";

		mvc.perform(get(url).with(as(owner)))
			.andExpect(status().isOk())
			.andExpect(jsonPath("$.configured").value(false))
			.andExpect(jsonPath("$.linked").value(false));
		mvc.perform(put(url).with(as(owner)).contentType(MediaType.APPLICATION_JSON)
			.content("{\"owner\":\"acme\",\"name\":\"shop\",\"installationId\":7}"))
			.andExpect(status().isServiceUnavailable())
			.andExpect(jsonPath("$.detail").value("GitHub is not set up on this server."));
	}

}
