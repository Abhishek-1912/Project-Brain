package com.projectbrain.agent;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;

import java.io.IOException;
import java.io.OutputStream;
import java.net.InetSocketAddress;
import java.nio.charset.StandardCharsets;
import java.time.Duration;
import java.util.ArrayList;
import java.util.List;
import java.util.UUID;
import java.util.concurrent.CountDownLatch;
import java.util.concurrent.TimeUnit;

import com.projectbrain.task.api.ContractInputs;
import com.sun.net.httpserver.HttpExchange;
import com.sun.net.httpserver.HttpServer;
import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.Test;
import tools.jackson.databind.json.JsonMapper;

/** Against a local stand-in for the AI service. */
class HttpAgentAiClientTest {

	private static final String STEP = """
			{"type":"step","step":{"step":1,"kind":"TOOL","toolName":"list_tasks","argumentSummary":"{}","inputTokens":0,"outputTokens":0,"durationMs":3,"outcome":"OK"},"usage":{"provider":"groq","model":"m","promptVersion":"agent-1","inputTokens":10,"outputTokens":5}}
			""";

	private static final String RESULT = """
			{"type":"result","status":"SUBMITTED","submission":{"summary":"Done"},"steps":[],"usage":{"provider":"groq","model":"m","promptVersion":"agent-1","inputTokens":10,"outputTokens":5}}
			""";

	private final JsonMapper json = JsonMapper.builder().build();

	private HttpServer server;

	private volatile String received;

	private volatile String authorization;

	@AfterEach
	void stop() {
		server.stop(0);
	}

	@Test
	void stepsArriveBeforeTheStreamEnds() throws Exception {
		CountDownLatch seen = new CountDownLatch(1);
		HttpAgentAiClient client = serve(exchange -> {
			OutputStream body = stream(exchange);
			write(body, STEP);
			// The result is sent only after the caller has handled the step.
			if (await(seen)) {
				write(body, RESULT);
			}
			body.close();
		});
		List<AgentAiClient.AgentStepEvent> steps = new ArrayList<>();

		AgentAiClient.AgentRunResponse response = client.run(request(), step -> {
			steps.add(step);
			seen.countDown();
		});

		assertThat(response.status()).isEqualTo("SUBMITTED");
		assertThat(response.submission().get("summary").asString()).isEqualTo("Done");
		assertThat(response.usage().inputTokens()).isEqualTo(10);
		assertThat(steps).singleElement().satisfies(step -> {
			assertThat(step.step().toolName()).isEqualTo("list_tasks");
			assertThat(step.usage().outputTokens()).isEqualTo(5);
		});
		assertThat(authorization).isEqualTo("Bearer service-token");
		assertThat(received).contains("\"runId\"").contains("\"timeCapSeconds\":900")
			.contains("\"mcpToken\":\"pb_secret\"").contains("\"acceptanceCriteria\":[\"Saved\"]")
			.contains("\"storyIds\":[]");
	}

	@Test
	void aStreamWithoutAResultFails() throws Exception {
		HttpAgentAiClient client = serve(exchange -> {
			OutputStream body = stream(exchange);
			write(body, STEP);
			body.close();
		});

		assertThatThrownBy(() -> client.run(request(), step -> {
		})).isInstanceOfSatisfying(AgentAiException.class, ex -> assertThat(ex.code()).isEqualTo("PROVIDER_ERROR"));
	}

	@Test
	void aRefusalKeepsItsSafeCodeAndUsage() throws Exception {
		HttpAgentAiClient client = serve(exchange -> {
			byte[] body = "{\"code\":\"RATE_LIMITED\",\"usage\":{\"provider\":\"groq\",\"model\":\"m\",\"promptVersion\":\"contract-draft-v1\",\"inputTokens\":7,\"outputTokens\":1}}"
				.getBytes(StandardCharsets.UTF_8);
			exchange.sendResponseHeaders(429, body.length);
			exchange.getResponseBody().write(body);
			exchange.close();
		});

		assertThatThrownBy(() -> client.draftContract(new AgentAiClient.DraftRequest("groq", "m",
				new AgentAiClient.DraftTask("T", ""), "Backend", List.of("PLAN"), List.of())))
			.isInstanceOfSatisfying(AgentAiException.class, ex -> {
				assertThat(ex.code()).isEqualTo("RATE_LIMITED");
				assertThat(ex.usage().inputTokens()).isEqualTo(7);
			});
	}

	@Test
	void releaseNotesAreReadWithTheirUsage() throws Exception {
		HttpAgentAiClient client = serve(exchange -> {
			assertThat(exchange.getRequestURI().getPath()).isEqualTo("/v1/release-notes");
			byte[] body = "{\"result\":{\"notes\":\"Better\"},\"usage\":{\"provider\":\"groq\",\"model\":\"m\",\"promptVersion\":\"release-notes-v1\",\"inputTokens\":7,\"outputTokens\":2}}"
				.getBytes(StandardCharsets.UTF_8);
			exchange.sendResponseHeaders(200, body.length);
			exchange.getResponseBody().write(body);
			exchange.close();
		});

		AgentAiClient.ReleaseNotes notes = client.releaseNotes(new AgentAiClient.ReleaseNotesRequest("groq", "m", "v1",
				"Draft", List.of(new AgentAiClient.ReleaseNoteItem("T", ""))));

		assertThat(notes.notes()).isEqualTo("Better");
		assertThat(notes.usage().outputTokens()).isEqualTo(2);
	}

	@Test
	void aStreamThatNeverEndsIsCutOff() throws Exception {
		CountDownLatch done = new CountDownLatch(1);
		serve(exchange -> {
			OutputStream body = stream(exchange);
			write(body, STEP);
			await(done);
			body.close();
		});
		HttpAgentAiClient impatient = new HttpAgentAiClient(url(), "service-token", json, Duration.ofMillis(500));

		assertThatThrownBy(() -> impatient.run(request(), step -> {
		})).isInstanceOfSatisfying(AgentAiException.class, ex -> assertThat(ex.code()).isEqualTo("PROVIDER_TIMEOUT"));
		done.countDown();
	}

	@Test
	void anUnreachableServiceIsReported() throws Exception {
		serve(exchange -> exchange.close());
		HttpAgentAiClient nowhere = new HttpAgentAiClient("http://127.0.0.1:1", "service-token", json,
				Duration.ofSeconds(5));

		assertThatThrownBy(() -> nowhere.run(request(), step -> {
		})).isInstanceOfSatisfying(AgentAiException.class,
				ex -> assertThat(ex.code()).isEqualTo("SERVICE_UNAVAILABLE"));
	}

	private interface Handler {

		void handle(HttpExchange exchange) throws IOException;

	}

	private HttpAgentAiClient serve(Handler handler) throws IOException {
		server = HttpServer.create(new InetSocketAddress("127.0.0.1", 0), 0);
		server.createContext("/", exchange -> {
			received = new String(exchange.getRequestBody().readAllBytes(), StandardCharsets.UTF_8);
			authorization = exchange.getRequestHeaders().getFirst("Authorization");
			handler.handle(exchange);
		});
		server.setExecutor(java.util.concurrent.Executors.newCachedThreadPool());
		server.start();
		return new HttpAgentAiClient(url(), "service-token", json, Duration.ofSeconds(10));
	}

	private String url() {
		return "http://127.0.0.1:" + server.getAddress().getPort();
	}

	private static OutputStream stream(HttpExchange exchange) throws IOException {
		exchange.getResponseHeaders().set("Content-Type", "application/x-ndjson");
		exchange.sendResponseHeaders(200, 0);
		return exchange.getResponseBody();
	}

	private static void write(OutputStream body, String line) throws IOException {
		body.write(line.getBytes(StandardCharsets.UTF_8));
		body.flush();
	}

	private static boolean await(CountDownLatch latch) {
		try {
			return latch.await(5, TimeUnit.SECONDS);
		}
		catch (InterruptedException ex) {
			Thread.currentThread().interrupt();
			return false;
		}
	}

	private static AgentAiClient.AgentRunRequest request() {
		return new AgentAiClient.AgentRunRequest(UUID.randomUUID(), UUID.randomUUID(), "groq", "m", "Prompt", "",
				List.of("list_tasks"), "PLAN",
				new AgentAiClient.Contract("Goal", List.of("Saved"), new ContractInputs(null, null, null, null)),
				List.of(), 1000, 20, 900, "http://localhost:8080/mcp", "pb_secret");
	}

}
