package com.projectbrain.requirement;

import java.net.http.HttpClient;
import java.time.Duration;
import java.util.ArrayList;
import java.util.List;
import java.util.Map;
import java.util.Set;

import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.beans.factory.annotation.Value;
import org.springframework.core.io.ByteArrayResource;
import org.springframework.http.ContentDisposition;
import org.springframework.http.HttpEntity;
import org.springframework.http.HttpHeaders;
import org.springframework.http.MediaType;
import org.springframework.http.client.JdkClientHttpRequestFactory;
import org.springframework.stereotype.Component;
import org.springframework.util.LinkedMultiValueMap;
import org.springframework.web.client.RestClient;
import org.springframework.web.client.RestClientException;
import tools.jackson.core.JacksonException;
import tools.jackson.databind.JsonNode;
import tools.jackson.databind.json.JsonMapper;

@Component
class HttpAiServiceClient implements AiServiceClient {

	static final String UNAVAILABLE = "SERVICE_UNAVAILABLE";

	private static final Set<String> KNOWN_CODES = Set.of("UNSUPPORTED_TYPE", "FILE_TOO_LARGE", "NO_TEXT",
			"TEXT_TOO_LONG", "CORRUPT_FILE", "RATE_LIMITED", "PROVIDER_TIMEOUT", "PROVIDER_ERROR", "PROVIDER_BUSY",
			"INVALID_OUTPUT");

	private final RestClient rest;

	private final JsonMapper json;

	@Autowired
	HttpAiServiceClient(@Value("${app.ai.service-url}") String baseUrl, @Value("${app.ai.service-token}") String token,
			JsonMapper json) {
		HttpClient http = HttpClient.newBuilder()
			.version(HttpClient.Version.HTTP_1_1)
			.connectTimeout(Duration.ofSeconds(5))
			.build();
		JdkClientHttpRequestFactory requests = new JdkClientHttpRequestFactory(http);
		// The AI service allows 60 seconds per attempt and may retry invalid output once.
		requests.setReadTimeout(Duration.ofSeconds(130));
		this.rest = RestClient.builder()
			.baseUrl(baseUrl)
			.requestFactory(requests)
			.defaultHeader(HttpHeaders.AUTHORIZATION, "Bearer " + token)
			.build();
		this.json = json;
	}

	@Override
	public ExtractedText extract(String filename, String contentType, byte[] content) {
		HttpHeaders partHeaders = new HttpHeaders();
		partHeaders.setContentType(MediaType.APPLICATION_OCTET_STREAM);
		partHeaders.setContentDisposition(ContentDisposition.formData().name("file").filename(filename).build());
		LinkedMultiValueMap<String, Object> form = new LinkedMultiValueMap<>();
		form.add("file", new HttpEntity<>(new ByteArrayResource(content), partHeaders));
		try {
			JsonNode body = rest.post()
				.uri("/v1/extract")
				.contentType(MediaType.MULTIPART_FORM_DATA)
				.body(form)
				.exchange((request, response) -> read(response.getStatusCode().is2xxSuccessful(),
						response.getBody().readAllBytes()), true);
			return new ExtractedText(body.required("text").asString(), body.required("characters").asInt());
		}
		catch (RestClientException | JacksonException ex) {
			throw new AiServiceException(UNAVAILABLE);
		}
	}

	@Override
	public GeneratedResult analyze(String text, List<ClarificationAnswer> answers) {
		return analyze(text, answers, List.of());
	}

	@Override
	public GeneratedResult analyze(String text, List<ClarificationAnswer> answers, List<String> alreadyAsked) {
		return analyze(text, answers, alreadyAsked, List.of());
	}

	@Override
	public GeneratedResult analyze(String text, List<ClarificationAnswer> answers, List<String> alreadyAsked,
			List<RequirementSummary> requirements) {
		return generate("/v1/analyze", Map.of("text", text, "answers", answers, "alreadyAsked", alreadyAsked,
				"requirements", requirements));
	}

	@Override
	public AnalysisParts analysisParts(String text, List<RequirementSummary> requirements) {
		try {
			JsonNode body = rest.post()
				.uri("/v1/analyze/parts")
				.contentType(MediaType.APPLICATION_JSON)
				.body(json.writeValueAsBytes(Map.of("text", text, "requirements", requirements)))
				.exchange((request, response) -> read(response.getStatusCode().is2xxSuccessful(),
						response.getBody().readAllBytes()), true);
			List<String> parts = new ArrayList<>();
			body.required("parts").forEach(part -> parts.add(part.asString()));
			return new AnalysisParts(parts, body.required("promptVersion").asString());
		}
		catch (RestClientException | JacksonException ex) {
			throw new AiServiceException(UNAVAILABLE);
		}
	}

	@Override
	public GeneratedResult analyzePart(String text, int part, int total, List<ClarificationAnswer> answers) {
		return generate("/v1/analyze/part", Map.of("text", text, "part", part, "total", total, "answers", answers));
	}

	@Override
	public GeneratedResult combineAnalysis(List<JsonNode> parts, List<ClarificationAnswer> answers,
			List<String> alreadyAsked, List<RequirementSummary> requirements) {
		return generate("/v1/analyze/combine",
				Map.of("parts", parts, "answers", answers, "alreadyAsked", alreadyAsked, "requirements", requirements));
	}

	@Override
	public GeneratedResult generateModuleStories(ModuleStoriesRequest request) {
		return generate("/v1/stories/module", request);
	}

	@Override
	public GeneratedResult checkStories(StoryCheckRequest request) {
		return generate("/v1/stories/check", request);
	}

	@Override
	public RequirementChunks requirementChunks(String text) {
		try {
			JsonNode body = rest.post()
				.uri("/v1/requirements/chunks")
				.contentType(MediaType.APPLICATION_JSON)
				.body(json.writeValueAsBytes(Map.of("text", text)))
				.exchange((request, response) -> read(response.getStatusCode().is2xxSuccessful(),
						response.getBody().readAllBytes()), true);
			return new RequirementChunks(body.required("chunks"), body.required("promptVersion").asString());
		}
		catch (RestClientException | JacksonException ex) {
			throw new AiServiceException(UNAVAILABLE);
		}
	}

	@Override
	public GeneratedResult extractRequirements(JsonNode lines) {
		return generate("/v1/requirements/extract", Map.of("lines", lines));
	}

	private static final Map<String, String> ARCHITECTURE_PATHS = Map.of("OVERVIEW", "/v1/architecture/overview",
			"DATA_MODEL", "/v1/architecture/data-model", "API_DESIGN", "/v1/architecture/api-design");

	@Override
	public GeneratedResult architectureStep(String step, ArchitectureStepRequest request) {
		String path = ARCHITECTURE_PATHS.get(step);
		if (path == null) {
			throw new IllegalArgumentException("Unknown architecture step");
		}
		return generate(path, ArchitectureRequestBody.of(json, request));
	}

	private GeneratedResult generate(String path, Object payload) {
		try {
			JsonNode body = rest.post()
				.uri(path)
				.contentType(MediaType.APPLICATION_JSON)
				.body(json.writeValueAsBytes(payload))
				.exchange((request, response) -> read(response.getStatusCode().is2xxSuccessful(),
						response.getBody().readAllBytes()), true);
			return new GeneratedResult(body.required("result"), readUsage(body.required("usage")));
		}
		catch (RestClientException | JacksonException ex) {
			throw new AiServiceException(UNAVAILABLE);
		}
	}

	private JsonNode read(boolean success, byte[] bytes) {
		if (success) {
			return json.readTree(bytes);
		}
		throw failure(bytes);
	}

	private AiServiceException failure(byte[] bytes) {
		try {
			JsonNode body = json.readTree(bytes);
			String code = body.path("code").asString("");
			return KNOWN_CODES.contains(code) ? new AiServiceException(code, usage(body.get("usage")))
					: new AiServiceException(UNAVAILABLE);
		}
		catch (JacksonException ex) {
			return new AiServiceException(UNAVAILABLE);
		}
	}

	private static AiUsage usage(JsonNode usage) {
		if (usage == null || !usage.isObject()) {
			return null;
		}
		return readUsage(usage);
	}

	private static AiUsage readUsage(JsonNode usage) {
		return new AiUsage(usage.required("provider").asString(), usage.required("model").asString(),
				usage.required("promptVersion").asString(), usage.required("inputTokens").asInt(),
				usage.required("outputTokens").asInt());
	}

}
