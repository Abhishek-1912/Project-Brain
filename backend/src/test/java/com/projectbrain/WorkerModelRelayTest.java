package com.projectbrain;

import static com.projectbrain.support.GitHubTestSupport.GITHUB;
import static org.assertj.core.api.Assertions.assertThat;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.post;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.jsonPath;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.status;

import java.util.List;
import java.util.concurrent.CopyOnWriteArrayList;
import java.util.function.Consumer;

import com.jayway.jsonpath.JsonPath;
import com.projectbrain.agent.AgentAiClient;
import com.projectbrain.agent.AgentAiException;
import com.projectbrain.support.CodingRunSeed;
import com.projectbrain.support.CodingRunSeed.Run;
import com.projectbrain.support.GitHubTestSupport;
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
import org.springframework.test.context.DynamicPropertyRegistry;
import org.springframework.test.context.DynamicPropertySource;
import org.springframework.test.context.TestPropertySource;
import org.springframework.test.web.servlet.MockMvc;
import org.springframework.test.web.servlet.ResultActions;
import tools.jackson.databind.JsonNode;
import tools.jackson.databind.json.JsonMapper;

@SpringBootTest
@AutoConfigureMockMvc
@Import(WorkerModelRelayTest.StubConfig.class)
@TestPropertySource(properties = { "SUPABASE_URL=http://127.0.0.1:1", "APP_CORS_ALLOWED_ORIGINS=http://localhost:5173",
		"projectbrain.ai.models[0].provider=groq", "projectbrain.ai.models[0].model=cheap",
		"projectbrain.ai.models[0].display-name=Cheap", "projectbrain.ai.models[0].billing-tier=PAID",
		"projectbrain.ai.models[0].input-usd-per-million=1", "projectbrain.ai.models[0].output-usd-per-million=2",
		"projectbrain.ai.models[0].tier=CHEAP" })
class WorkerModelRelayTest extends TeamApiTestBase {

	private static final String CALL = """
			{"messages":[{"role":"system","content":"You write code."},{"role":"user","content":"Add login."}],
			 "tools":[{"name":"read_file","description":"Read","parameters":{"type":"object"}}],
			 "maxOutputTokens":%d}
			""";

	@Autowired
	private MockMvc mvc;

	@Autowired
	private StubAi ai;

	@DynamicPropertySource
	static void github(DynamicPropertyRegistry registry) {
		GitHubTestSupport.register(registry);
	}

	@BeforeEach
	void reset() {
		GITHUB.clear();
		GitHubTestSupport.privateRepository("acme", "shop", 42);
		ai.requests.clear();
		ai.next = null;
	}

	@Test
	void usageIsRecordedOnTheRunBeforeTheReply() throws Exception {
		Run run = CodingRunSeed.codingRun();
		String token = claim(run);

		call(run, token, 500).andExpect(status().isOk())
			.andExpect(jsonPath("$.message.content").value("Done."))
			.andExpect(jsonPath("$.usage.inputTokens").value(100))
			.andExpect(jsonPath("$.usage.outputTokens").value(20));
		call(run, token, 500).andExpect(status().isOk());

		assertThat(countRows("SELECT count(*) FROM brain.ai_runs WHERE id = ? AND input_tokens = 200 "
				+ "AND output_tokens = 40 AND cost_usd > 0", run.id())).isEqualTo(1);
		JsonNode sent = ai.requests.get(0);
		assertThat(sent.get("provider").asString()).isEqualTo("groq");
		assertThat(sent.get("model").asString()).isEqualTo("cheap");
		assertThat(sent.get("maxOutputTokens").asInt()).isEqualTo(500);
		assertThat(sent.get("messages").size()).isEqualTo(2);
	}

	@Test
	void aCallThatWouldPassTheTokenCapIsRefusedWithoutCallingTheModel() throws Exception {
		Run run = CodingRunSeed.codingRun();
		execute("UPDATE brain.agent_definition_versions SET max_tokens_per_run = 1000 WHERE organization_id = ?",
				run.org());
		String token = claim(run);

		call(run, token, 2000).andExpect(status().isConflict()).andExpect(jsonPath("$.code").value("TOKEN_CAP"));

		assertThat(ai.requests).isEmpty();
	}

	@Test
	void aUsedUpBudgetRefusesTheCall() throws Exception {
		Run run = CodingRunSeed.codingRun();
		String token = claim(run);
		execute("UPDATE brain.organization_budgets SET monthly_token_limit = 0 WHERE organization_id = ?", run.org());

		call(run, token, 500).andExpect(status().isConflict()).andExpect(jsonPath("$.code").value("BUDGET"));

		assertThat(ai.requests).isEmpty();
	}

	@Test
	void anEndedRunCannotCallTheModel() throws Exception {
		Run run = CodingRunSeed.codingRun();
		String token = claim(run);
		execute("UPDATE brain.ai_runs SET status = 'FAILED' WHERE id = ?", run.id());

		call(run, token, 500).andExpect(status().isUnauthorized());

		assertThat(ai.requests).isEmpty();
	}

	@Test
	void aProviderErrorIsASafeCodeAndItsTokensAreKept() throws Exception {
		Run run = CodingRunSeed.codingRun();
		String token = claim(run);
		ai.next = new AgentAiException("RATE_LIMITED", new AgentAiClient.Usage("groq", "cheap", "r", 10, 0));

		call(run, token, 500).andExpect(status().isBadGateway()).andExpect(jsonPath("$.code").value("RATE_LIMITED"));

		assertThat(countRows("SELECT count(*) FROM brain.ai_runs WHERE id = ? AND input_tokens = 10", run.id()))
			.isEqualTo(1);
	}

	@Test
	void anOversizedCallIsRefused() throws Exception {
		Run run = CodingRunSeed.codingRun();
		String token = claim(run);
		String huge = CALL.formatted(500).replace("Add login.", "x".repeat(410_000));

		mvc.perform(post("/api/v1/worker/runs/" + run.id() + "/model").header("Authorization", "Bearer " + token)
			.contentType(MediaType.APPLICATION_JSON)
			.content(huge)).andExpect(status().isUnprocessableEntity());

		assertThat(ai.requests).isEmpty();
	}

	private String claim(Run run) throws Exception {
		String body = mvc.perform(post("/api/v1/worker/claim").contentType(MediaType.APPLICATION_JSON)
			.content("{\"runId\":\"" + run.id() + "\",\"ticket\":\"" + run.ticket() + "\"}"))
			.andExpect(status().isOk())
			.andReturn().getResponse().getContentAsString();
		return JsonPath.read(body, "$.runToken");
	}

	private ResultActions call(Run run, String token, int maxOutputTokens) throws Exception {
		return mvc.perform(post("/api/v1/worker/runs/" + run.id() + "/model").header("Authorization", "Bearer " + token)
			.contentType(MediaType.APPLICATION_JSON)
			.content(CALL.formatted(maxOutputTokens)));
	}

	@TestConfiguration
	static class StubConfig {

		@Bean
		@Primary
		StubAi stubAgentAi() {
			return new StubAi();
		}

	}

	static class StubAi implements AgentAiClient {

		private final JsonMapper json = JsonMapper.builder().build();

		final List<JsonNode> requests = new CopyOnWriteArrayList<>();

		volatile AgentAiException next;

		@Override
		public AgentRunResponse run(AgentRunRequest request, Consumer<AgentStepEvent> onStep) {
			throw new AgentAiException("SERVICE_UNAVAILABLE");
		}

		@Override
		public ContractDraft draftContract(DraftRequest request) {
			throw new AgentAiException("SERVICE_UNAVAILABLE");
		}

		@Override
		public JsonNode modelCall(JsonNode request) {
			requests.add(request);
			if (next != null) {
				throw next;
			}
			return json.readTree("""
					{"message":{"role":"assistant","content":"Done.","toolCalls":[],"providerData":null},
					 "usage":{"provider":"groq","model":"cheap","promptVersion":"worker-relay-1",
					          "inputTokens":100,"outputTokens":20}}
					""");
		}

	}

}
