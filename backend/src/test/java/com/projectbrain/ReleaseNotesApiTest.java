package com.projectbrain;

import static org.assertj.core.api.Assertions.assertThat;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.post;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.jsonPath;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.status;

import java.util.List;
import java.util.UUID;
import java.util.concurrent.CopyOnWriteArrayList;
import java.util.function.Consumer;

import com.jayway.jsonpath.JsonPath;
import com.projectbrain.agent.AgentAiClient;
import com.projectbrain.agent.AgentAiException;
import com.projectbrain.support.TeamApiTestBase;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.test.context.SpringBootTest;
import org.springframework.boot.test.context.TestConfiguration;
import org.springframework.boot.webmvc.test.autoconfigure.AutoConfigureMockMvc;
import org.springframework.context.annotation.Bean;
import org.springframework.context.annotation.Import;
import org.springframework.context.annotation.Primary;
import org.springframework.http.MediaType;
import org.springframework.test.context.TestPropertySource;
import org.springframework.test.web.servlet.MockMvc;
import org.springframework.test.web.servlet.ResultActions;

@SpringBootTest
@AutoConfigureMockMvc
@Import(ReleaseNotesApiTest.Fakes.class)
@TestPropertySource(properties = { "SUPABASE_URL=http://127.0.0.1:1", "APP_CORS_ALLOWED_ORIGINS=http://localhost:5173",
		"AI_PROVIDER=groq",
		"projectbrain.ai.models[0].provider=groq", "projectbrain.ai.models[0].model=strong",
		"projectbrain.ai.models[0].display-name=Strong", "projectbrain.ai.models[0].billing-tier=PAID",
		"projectbrain.ai.models[0].input-usd-per-million=1", "projectbrain.ai.models[0].output-usd-per-million=2",
		"projectbrain.ai.models[0].tier=STRONG",
		"projectbrain.ai.models[1].provider=groq", "projectbrain.ai.models[1].model=cheap",
		"projectbrain.ai.models[1].display-name=Cheap", "projectbrain.ai.models[1].billing-tier=PAID",
		"projectbrain.ai.models[1].input-usd-per-million=1", "projectbrain.ai.models[1].output-usd-per-million=2",
		"projectbrain.ai.models[1].tier=CHEAP" })
class ReleaseNotesApiTest extends TeamApiTestBase {

	@Autowired
	private MockMvc mvc;

	@Autowired
	private NotesAi ai;

	@BeforeEach
	void reset() {
		ai.requests.clear();
		ai.failure = null;
	}

	@Test
	void improvedNotesAreReturnedAndRecordedButNotSaved() throws Exception {
		Fixture f = fixture();

		improve(f, f.owner, "# v1 draft").andExpect(status().isOk())
			.andExpect(jsonPath("$.notes").value("Better notes"));

		AgentAiClient.ReleaseNotesRequest sent = ai.requests.get(0);
		assertThat(sent.releaseName()).isEqualTo("v1");
		assertThat(sent.draft()).isEqualTo("# v1 draft");
		assertThat(sent.items()).singleElement().satisfies(item -> {
			assertThat(item.title()).isEqualTo("Add login");
			assertThat(item.summary()).isEqualTo("People sign in");
		});
		assertThat(countRows("SELECT count(*) FROM brain.ai_runs WHERE organization_id = ? AND run_type = "
				+ "'RELEASE_NOTES' AND status = 'SUCCEEDED' AND input_tokens = 1000 AND output_tokens = 500 "
				+ "AND cost_usd > 0 AND task_id IS NULL", f.org)).isEqualTo(1);
		assertThat(countRows("SELECT count(*) FROM brain.releases WHERE id = ? AND notes IS NULL AND version = 1",
				f.release)).isEqualTo(1);
	}

	@Test
	void membersCannotImproveNotes() throws Exception {
		Fixture f = fixture();
		improve(f, seedMember(f.org, "MEMBER"), "x").andExpect(status().isForbidden());
		assertThat(ai.requests).isEmpty();
	}

	@Test
	void aProjectManagerAgentIsNeeded() throws Exception {
		Fixture f = fixture();
		execute("UPDATE brain.agent_definitions SET active = false WHERE organization_id = ? AND key = 'PROJECT_MANAGER'",
				f.org);
		improve(f, f.owner, "x").andExpect(status().isUnprocessableContent())
			.andExpect(jsonPath("$.detail").value("Add an active PM agent first."));
		assertThat(ai.requests).isEmpty();
	}

	@Test
	void aUsedUpBudgetStopsTheCall() throws Exception {
		Fixture f = fixture();
		execute("INSERT INTO brain.organization_budgets (organization_id, monthly_token_limit) VALUES (?, 0) "
				+ "ON CONFLICT (organization_id) DO UPDATE SET monthly_token_limit = 0", f.org);
		improve(f, f.owner, "x").andExpect(status().isConflict())
			.andExpect(jsonPath("$.detail").value(org.hamcrest.Matchers.startsWith("The monthly AI budget is used up.")));
		assertThat(ai.requests).isEmpty();
		assertThat(countRows("SELECT count(*) FROM brain.ai_runs WHERE organization_id = ?", f.org)).isZero();
	}

	@Test
	void aFailedCallKeepsNothingButTheRun() throws Exception {
		Fixture f = fixture();
		ai.failure = new AgentAiException("RATE_LIMITED");

		improve(f, f.owner, "x").andExpect(status().isBadGateway())
			.andExpect(jsonPath("$.detail").value("The notes could not be improved. Try again."));

		assertThat(countRows("SELECT count(*) FROM brain.ai_runs WHERE organization_id = ? AND run_type = "
				+ "'RELEASE_NOTES' AND status = 'FAILED' AND error_code = 'RATE_LIMITED'", f.org)).isEqualTo(1);
	}

	@Test
	void signedOffNotesCannotBeImproved() throws Exception {
		Fixture f = fixture();
		execute("UPDATE brain.releases SET status = 'SIGNED_OFF', signed_off_at = now(), signed_off_by = ? WHERE id = ?",
				f.owner, f.release);
		improve(f, f.owner, "x").andExpect(status().isConflict())
			.andExpect(jsonPath("$.detail").value("A signed-off release cannot be changed."));
	}

	private ResultActions improve(Fixture f, UUID user, String draft) throws Exception {
		return mvc.perform(post(ORGS + "/" + f.org + "/releases/" + f.release + "/notes/improve").with(as(user))
			.contentType(MediaType.APPLICATION_JSON)
			.content("{\"draft\":\"" + draft + "\"}"));
	}

	private record Fixture(UUID owner, UUID org, UUID release) {
	}

	/** An organization with the standard agents, and a draft release holding one Done task. */
	private Fixture fixture() throws Exception {
		UUID owner = seedProfile();
		String body = mvc.perform(post(ORGS).with(as(owner)).contentType(MediaType.APPLICATION_JSON)
			.content("{\"name\":\"Notes\",\"slug\":\"notes-" + UUID.randomUUID() + "\"}"))
			.andExpect(status().isCreated())
			.andReturn().getResponse().getContentAsString();
		UUID org = UUID.fromString(JsonPath.read(body, "$.id"));
		UUID project = seedProject(org, owner, "ACTIVE");
		UUID task = UUID.randomUUID();
		execute("INSERT INTO brain.tasks (id, organization_id, project_id, title, description, status, created_by) "
				+ "VALUES (?, ?, ?, 'Add login', 'People sign in', 'DONE', ?)", task, org, project, owner);
		UUID release = UUID.randomUUID();
		execute("INSERT INTO brain.releases (id, organization_id, project_id, name, status, created_by, version) "
				+ "VALUES (?, ?, ?, 'v1', 'DRAFT', ?, 1)", release, org, project, owner);
		execute("INSERT INTO brain.release_items (organization_id, release_id, task_id) VALUES (?, ?, ?)", org, release,
				task);
		return new Fixture(owner, org, release);
	}

	@TestConfiguration
	static class Fakes {

		@Bean
		@Primary
		NotesAi notesAgentAi() {
			return new NotesAi();
		}

	}

	static class NotesAi implements AgentAiClient {

		final List<ReleaseNotesRequest> requests = new CopyOnWriteArrayList<>();

		volatile AgentAiException failure;

		@Override
		public ReleaseNotes releaseNotes(ReleaseNotesRequest request) {
			requests.add(request);
			if (failure != null) {
				throw failure;
			}
			return new ReleaseNotes("Better notes", new Usage("groq", "cheap", "release-notes-v1", 1000, 500));
		}

		@Override
		public AgentRunResponse run(AgentRunRequest request, Consumer<AgentStepEvent> onStep) {
			throw new UnsupportedOperationException();
		}

		@Override
		public ContractDraft draftContract(DraftRequest request) {
			throw new UnsupportedOperationException();
		}

	}

}
