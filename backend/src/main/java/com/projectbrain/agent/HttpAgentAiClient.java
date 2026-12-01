package com.projectbrain.agent;

import java.io.BufferedReader;
import java.io.IOException;
import java.io.InputStream;
import java.io.InputStreamReader;
import java.net.URI;
import java.net.http.HttpClient;
import java.net.http.HttpRequest;
import java.net.http.HttpResponse;
import java.net.http.HttpTimeoutException;
import java.nio.charset.StandardCharsets;
import java.time.Duration;
import java.util.ArrayList;
import java.util.List;
import java.util.concurrent.Executors;
import java.util.concurrent.ScheduledExecutorService;
import java.util.concurrent.ScheduledFuture;
import java.util.concurrent.TimeUnit;
import java.util.concurrent.atomic.AtomicBoolean;
import java.util.function.Consumer;
import java.util.regex.Pattern;

import jakarta.annotation.PreDestroy;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.beans.factory.annotation.Value;
import org.springframework.stereotype.Component;
import tools.jackson.core.JacksonException;
import tools.jackson.databind.JsonNode;
import tools.jackson.databind.json.JsonMapper;

@Component
class HttpAgentAiClient implements AgentAiClient {

	private static final String UNAVAILABLE = "SERVICE_UNAVAILABLE";

	private static final Pattern SAFE_CODE = Pattern.compile("[A-Z_]{1,40}");

	/** A little more than the 15 minute run cap, which the AI service enforces itself. */
	private static final Duration RUN_TIMEOUT = Duration.ofMinutes(17);

	private static final Duration DRAFT_TIMEOUT = Duration.ofSeconds(60);

	private static final Duration MODEL_CALL_TIMEOUT = Duration.ofSeconds(120);

	private final HttpClient http = HttpClient.newBuilder()
		.version(HttpClient.Version.HTTP_1_1)
		.connectTimeout(Duration.ofSeconds(5))
		.build();

	private final ScheduledExecutorService watchdog = Executors.newSingleThreadScheduledExecutor(task -> {
		Thread thread = new Thread(task, "agent-ai-timeout");
		thread.setDaemon(true);
		return thread;
	});

	private final String baseUrl;

	private final String token;

	private final JsonMapper json;

	private final Duration runTimeout;

	@Autowired
	HttpAgentAiClient(@Value("${app.ai.service-url}") String baseUrl, @Value("${app.ai.service-token}") String token,
			JsonMapper json) {
		this(baseUrl, token, json, RUN_TIMEOUT);
	}

	HttpAgentAiClient(String baseUrl, String token, JsonMapper json, Duration runTimeout) {
		this.baseUrl = baseUrl;
		this.token = token;
		this.json = json;
		this.runTimeout = runTimeout;
	}

	@PreDestroy
	void stop() {
		watchdog.shutdownNow();
	}

	@Override
	public AgentRunResponse run(AgentRunRequest request, Consumer<AgentStepEvent> onStep) {
		HttpResponse<InputStream> response = send("/v1/agent/run", request, runTimeout);
		AtomicBoolean timedOut = new AtomicBoolean();
		// The request timeout covers only the headers, so the stream is closed if it outlives the run.
		ScheduledFuture<?> cutOff = watchdog.schedule(() -> {
			timedOut.set(true);
			close(response.body());
		}, runTimeout.toMillis(), TimeUnit.MILLISECONDS);
		try (InputStream body = response.body();
				BufferedReader lines = new BufferedReader(new InputStreamReader(body, StandardCharsets.UTF_8))) {
			if (response.statusCode() != 200) {
				throw failure(body.readAllBytes());
			}
			String line;
			while ((line = lines.readLine()) != null) {
				JsonNode event = json.readTree(line);
				if ("step".equals(event.path("type").asString(""))) {
					onStep.accept(new AgentStepEvent(step(event.required("step")), usage(event.required("usage"))));
				}
				else if ("result".equals(event.path("type").asString(""))) {
					return result(event);
				}
			}
			throw new AgentAiException(timedOut.get() ? "PROVIDER_TIMEOUT" : "PROVIDER_ERROR");
		}
		catch (IOException ex) {
			throw new AgentAiException(timedOut.get() ? "PROVIDER_TIMEOUT" : "PROVIDER_ERROR");
		}
		catch (JacksonException ex) {
			throw new AgentAiException(timedOut.get() ? "PROVIDER_TIMEOUT" : "PROVIDER_ERROR");
		}
		finally {
			cutOff.cancel(false);
		}
	}

	@Override
	public ContractDraft draftContract(DraftRequest request) {
		HttpResponse<InputStream> response = send("/v1/contract-draft", request, DRAFT_TIMEOUT);
		try (InputStream body = response.body()) {
			byte[] bytes = body.readAllBytes();
			if (response.statusCode() != 200) {
				throw failure(bytes);
			}
			JsonNode answer = json.readTree(bytes);
			JsonNode draft = answer.required("result");
			return new ContractDraft(draft.required("goal").asString(), strings(draft.required("acceptanceCriteria")),
					draft.required("outputKind").asString(), strings(draft.required("searches")),
					usage(answer.required("usage")));
		}
		catch (IOException | JacksonException ex) {
			throw new AgentAiException("PROVIDER_ERROR");
		}
	}

	@Override
	public ReleaseNotes releaseNotes(ReleaseNotesRequest request) {
		HttpResponse<InputStream> response = send("/v1/release-notes", request, DRAFT_TIMEOUT);
		try (InputStream body = response.body()) {
			byte[] bytes = body.readAllBytes();
			if (response.statusCode() != 200) {
				throw failure(bytes);
			}
			JsonNode answer = json.readTree(bytes);
			return new ReleaseNotes(answer.required("result").required("notes").asString(),
					usage(answer.required("usage")));
		}
		catch (IOException | JacksonException ex) {
			throw new AgentAiException("PROVIDER_ERROR");
		}
	}

	@Override
	public JsonNode modelCall(JsonNode request) {
		HttpResponse<InputStream> response = send("/v1/model/call", request, MODEL_CALL_TIMEOUT);
		try (InputStream body = response.body()) {
			byte[] bytes = body.readAllBytes();
			if (response.statusCode() != 200) {
				throw failure(bytes);
			}
			return json.readTree(bytes);
		}
		catch (IOException | JacksonException ex) {
			throw new AgentAiException("PROVIDER_ERROR");
		}
	}

	private HttpResponse<InputStream> send(String path, Object payload, Duration timeout) {
		HttpRequest request = HttpRequest.newBuilder(URI.create(baseUrl + path))
			.timeout(timeout)
			.header("Authorization", "Bearer " + token)
			.header("Content-Type", "application/json")
			.POST(HttpRequest.BodyPublishers.ofByteArray(json.writeValueAsBytes(payload)))
			.build();
		try {
			return http.send(request, HttpResponse.BodyHandlers.ofInputStream());
		}
		catch (HttpTimeoutException ex) {
			throw new AgentAiException("PROVIDER_TIMEOUT");
		}
		catch (IOException ex) {
			throw new AgentAiException(UNAVAILABLE);
		}
		catch (InterruptedException ex) {
			Thread.currentThread().interrupt();
			throw new AgentAiException(UNAVAILABLE);
		}
	}

	private AgentRunResponse result(JsonNode event) {
		List<Step> steps = new ArrayList<>();
		event.path("steps").forEach(item -> steps.add(step(item)));
		return new AgentRunResponse(event.required("status").asString(), text(event, "errorCode"),
				text(event, "reason"), event.get("submission"), steps, usage(event.required("usage")));
	}

	private AgentAiException failure(byte[] bytes) {
		try {
			JsonNode body = json.readTree(bytes);
			String code = body.path("code").asString("");
			if (!SAFE_CODE.matcher(code).matches()) {
				return new AgentAiException(UNAVAILABLE);
			}
			JsonNode usage = body.get("usage");
			return new AgentAiException(code, usage == null || !usage.isObject() ? null : usage(usage));
		}
		catch (JacksonException ex) {
			return new AgentAiException(UNAVAILABLE);
		}
	}

	private static Step step(JsonNode step) {
		return new Step(step.required("step").asInt(), step.required("kind").asString(), text(step, "toolName"),
				text(step, "argumentSummary"), step.required("inputTokens").asInt(),
				step.required("outputTokens").asInt(), step.required("durationMs").asInt(),
				step.required("outcome").asString());
	}

	private static Usage usage(JsonNode usage) {
		return new Usage(usage.required("provider").asString(), usage.required("model").asString(),
				usage.required("promptVersion").asString(), usage.required("inputTokens").asInt(),
				usage.required("outputTokens").asInt());
	}

	private static String text(JsonNode node, String field) {
		JsonNode value = node.get(field);
		return value == null || value.isNull() ? null : value.asString();
	}

	private static List<String> strings(JsonNode array) {
		List<String> values = new ArrayList<>();
		array.forEach(item -> values.add(item.asString()));
		return values;
	}

	private static void close(InputStream stream) {
		try {
			stream.close();
		}
		catch (IOException ex) {
			// The reader reports the failure.
		}
	}

}
