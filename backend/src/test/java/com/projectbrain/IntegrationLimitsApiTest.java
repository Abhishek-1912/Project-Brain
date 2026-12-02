package com.projectbrain;

import static com.projectbrain.support.GitHubTestSupport.GITHUB;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.jsonPath;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.status;

import java.util.Base64;
import java.util.Map;
import java.util.UUID;

import com.projectbrain.delivery.FakeGitHub;
import com.projectbrain.support.GitHubTestSupport;
import com.projectbrain.support.PlansApiTestBase;
import org.junit.jupiter.api.AfterAll;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.springframework.test.context.DynamicPropertyRegistry;
import org.springframework.test.context.DynamicPropertySource;
import org.springframework.test.context.TestPropertySource;
import org.springframework.test.web.servlet.ResultActions;

@TestPropertySource(properties = { "projectbrain.worker.watchdog-enabled=false", "projectbrain.github.watch-enabled=false" })
class IntegrationLimitsApiTest extends PlansApiTestBase {

	private static final FakeGitHub JIRA = new FakeGitHub();

	private static long nextInstallation = 5000;

	@DynamicPropertySource
	static void fakes(DynamicPropertyRegistry registry) {
		GitHubTestSupport.register(registry);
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
		JIRA.on("GET", "/rest/api/3/myself", 200, "{\"accountId\":\"bot\"}");
		GITHUB.clear();
		GitHubTestSupport.privateRepository("acme", "shop", 42);
		GitHubTestSupport.privateRepository("acme", "blog", 43);
	}

	private Org limited(int integrations) throws Exception {
		Org o = org();
		seedSubscription(o, "STARTER", "ACTIVE", null);
		setOverrides(o, "{\"integrations\": " + integrations + "}");
		return o;
	}

	private ResultActions connectJira(Org o) throws Exception {
		return put(o.owner(), o.path("/jira-connection"), Map.of("siteUrl", "https://acme.atlassian.net",
				"accountEmail", "bot@example.test", "apiToken", "jira-secret"));
	}

	private ResultActions link(Org o, UUID project, String name, long installation) throws Exception {
		GITHUB.on("POST", "/app/installations/" + installation + "/access_tokens", 201,
				"{\"token\":\"ghs_test\",\"expires_at\":\"2999-01-01T00:00:00Z\"}");
		return put(o.owner(), o.path("/projects/" + project + "/repository"),
				Map.of("owner", "acme", "name", name, "installationId", installation));
	}

	@Test
	void jiraAndEachLinkedProjectCountAndFreeSlotsComeBack() throws Exception {
		Org o = limited(2);
		long installation = ++nextInstallation;
		UUID p1 = seedProject(o.id(), o.owner(), "ACTIVE");
		UUID p2 = seedProject(o.id(), o.owner(), "ACTIVE");
		connectJira(o).andExpect(status().isOk());
		connectJira(o).andExpect(status().isOk()); // reconnecting is not a new integration
		link(o, p1, "shop", installation).andExpect(status().isOk());
		link(o, p1, "shop", installation).andExpect(status().isOk()); // relinking the same project is not new
		link(o, p2, "blog", installation).andExpect(status().isConflict())
			.andExpect(jsonPath("$.code").value("PLAN_LIMIT_REACHED"))
			.andExpect(jsonPath("$.detail").value("Your plan allows 2 integrations. Ask the platform owner to change your plan."))
			.andExpect(jsonPath("$.used").value(2));
		delete(o.owner(), o.path("/projects/" + p1 + "/repository")).andExpect(status().is2xxSuccessful());
		link(o, p2, "blog", installation).andExpect(status().isOk());
		delete(o.owner(), o.path("/jira-connection")).andExpect(status().is2xxSuccessful());
		link(o, p1, "shop", installation).andExpect(status().isOk());
	}

	@Test
	void jiraIsRefusedWhenTheLimitIsAlreadyUsedByRepositories() throws Exception {
		Org o = limited(1);
		long installation = ++nextInstallation;
		UUID p1 = seedProject(o.id(), o.owner(), "ACTIVE");
		link(o, p1, "shop", installation).andExpect(status().isOk());
		connectJira(o).andExpect(status().isConflict()).andExpect(jsonPath("$.code").value("PLAN_LIMIT_REACHED"));
	}

	@Test
	void internalIsNeverRefused() throws Exception {
		Org o = org();
		seedSubscription(o, "INTERNAL", "ACTIVE", null);
		connectJira(o).andExpect(status().isOk());
	}

}
