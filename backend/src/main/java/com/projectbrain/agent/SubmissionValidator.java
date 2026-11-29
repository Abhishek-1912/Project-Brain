package com.projectbrain.agent;

import java.nio.charset.StandardCharsets;
import java.util.List;
import java.util.Map;
import java.util.Optional;
import java.util.Set;
import java.util.function.Predicate;

import org.springframework.stereotype.Component;
import tools.jackson.databind.JsonNode;
import tools.jackson.databind.json.JsonMapper;

/** The same shapes, required fields and limits the AI service applies, checked again before anything is saved. */
@Component
class SubmissionValidator {

	static final int MAX_BYTES = 300 * 1024;

	private static final Map<String, List<String>> REQUIRED_BY_KIND = Map.of("PLAN", List.of("plan"), "DRAFT_CODE",
			List.of("plan", "files"), "TEST_CASES", List.of("testCases"), "DESIGN_NOTES", List.of("sections"),
			"RELEASE_STEPS", List.of("plan"), "TASK_BREAKDOWN", List.of("tasks"), "DOCUMENT", List.of("sections"));

	private static final Predicate<JsonNode> LINE = text(1, 2000);

	private static final Predicate<JsonNode> CRITERION = text(1, 1000);

	private static final Predicate<JsonNode> SECTION = object(
			Map.of("title", text(1, 200), "body", text(1, 20_000)), Set.of("title", "body"));

	private static final Predicate<JsonNode> FILE = object(
			Map.of("path", text(1, 200), "language", text(0, 40), "content", text(0, 50_000)),
			Set.of("path", "content"));

	private static final Predicate<JsonNode> TEST_CASE = object(
			Map.of("title", text(1, 200), "steps", list(30, LINE), "expected", text(1, 2000)),
			Set.of("title", "expected"));

	private static final Predicate<JsonNode> TASK = object(Map.of("title", text(1, 200), "description", text(0, 5000),
			"acceptanceCriteria", list(20, CRITERION), "jobRole", text(0, 60)), Set.of("title"));

	private static final Predicate<JsonNode> REPORT = object(
			Map.of("criterion", CRITERION, "met", JsonNode::isBoolean, "reason", text(0, 1000)),
			Set.of("criterion", "met"));

	private static final Map<String, Predicate<JsonNode>> FIELDS = Map.of("summary", text(1, 2000), "plan",
			list(30, LINE), "sections", list(30, SECTION), "files", list(30, FILE), "testCases", list(100, TEST_CASE),
			"tasks", list(30, TASK), "criteria", list(20, REPORT));

	private final JsonMapper json;

	SubmissionValidator(JsonMapper json) {
		this.json = json;
	}

	void validate(String outputKind, JsonNode content) {
		schemaProblem(content).or(() -> requiredProblem(outputKind, content))
			.or(() -> sizeProblem(content))
			.ifPresent(problem -> {
				throw new InvalidSubmissionException(problem);
			});
	}

	Optional<String> schemaProblem(JsonNode content) {
		if (content == null || !content.isObject()) {
			return Optional.of("The submission is not an object.");
		}
		for (Map.Entry<String, JsonNode> field : content.properties()) {
			Predicate<JsonNode> rule = FIELDS.get(field.getKey());
			if (rule == null) {
				return Optional.of("The submission has a field that is not allowed.");
			}
			if (!rule.test(field.getValue())) {
				return Optional.of("The field " + field.getKey() + " has the wrong shape or is too long.");
			}
		}
		return content.has("summary") ? Optional.empty() : Optional.of("The summary is missing.");
	}

	Optional<String> requiredProblem(String outputKind, JsonNode content) {
		if (content == null) {
			return Optional.of("The submission is missing.");
		}
		return REQUIRED_BY_KIND.get(outputKind)
			.stream()
			.filter(field -> content.path(field).isEmpty())
			.findFirst()
			.map(field -> "The field " + field + " is required and empty.");
	}

	Optional<String> sizeProblem(JsonNode content) {
		return content != null && json.writeValueAsString(content).getBytes(StandardCharsets.UTF_8).length > MAX_BYTES
				? Optional.of("The submission is larger than 300 KB.") : Optional.empty();
	}

	/** Length counts characters, not UTF-16 units. A null character cannot be stored. */
	private static Predicate<JsonNode> text(int min, int max) {
		return node -> {
			if (!node.isString()) {
				return false;
			}
			String value = node.asString();
			int length = value.codePointCount(0, value.length());
			return length >= min && length <= max && value.indexOf('\0') < 0;
		};
	}

	private static Predicate<JsonNode> list(int max, Predicate<JsonNode> item) {
		return node -> node.isArray() && node.size() <= max && node.valueStream().allMatch(item);
	}

	private static Predicate<JsonNode> object(Map<String, Predicate<JsonNode>> fields, Set<String> required) {
		return node -> node.isObject() && required.stream().allMatch(node::has) && node.properties()
			.stream()
			.allMatch(field -> fields.containsKey(field.getKey()) && fields.get(field.getKey()).test(field.getValue()));
	}

}
