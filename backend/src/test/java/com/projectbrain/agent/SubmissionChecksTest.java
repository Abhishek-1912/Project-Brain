package com.projectbrain.agent;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;

import java.time.Instant;
import java.util.List;
import java.util.UUID;

import com.projectbrain.task.api.ContractInputs;
import com.projectbrain.task.api.TaskContract;
import org.junit.jupiter.api.Test;
import tools.jackson.databind.JsonNode;
import tools.jackson.databind.json.JsonMapper;

class SubmissionChecksTest {

	private static final String GOOD = """
			{"summary":"Drafted","plan":["Add a route"],"sections":[],"testCases":[],"tasks":[],
			 "files":[{"path":"src/main/Booking.java","language":"java","content":"class Booking {}"}],
			 "criteria":[{"criterion":"Saved","met":true,"reason":"Yes"},{"criterion":"Numbered","met":false,"reason":"No"}]}
			""";

	private final JsonMapper json = JsonMapper.builder().build();

	private final SubmissionValidator validator = new SubmissionValidator(json);

	private final SubmissionChecks checks = new SubmissionChecks(validator);

	@Test
	void aGoodSubmissionPassesEveryCheck() {
		validator.validate("DRAFT_CODE", read(GOOD));

		assertThat(checks.run(contract("DRAFT_CODE"), read(GOOD))).allSatisfy(result -> {
			assertThat(result.passed()).as(result.name()).isTrue();
			assertThat(result.message()).isNotBlank();
		}).extracting(SubmissionChecks.CheckResult::name)
			.containsExactly("CRITERIA_ANSWERED", "SCHEMA_VALID", "REQUIRED_SECTIONS", "SIZE_LIMITS", "SAFE_PATHS");
	}

	@Test
	void criteriaMustBeAnsweredOnceEachInOrder() {
		for (String bad : List.of(
				GOOD.replace(",{\"criterion\":\"Numbered\",\"met\":false,\"reason\":\"No\"}", ""),
				GOOD.replace("\"criterion\":\"Saved\"", "\"criterion\":\"Something else\""),
				GOOD.replace("\"criterion\":\"Saved\"", "\"criterion\":\"Numbered\""))) {
			assertThat(failed("DRAFT_CODE", bad)).containsExactly("CRITERIA_ANSWERED");
		}
	}

	@Test
	void unsafeFilePathsFail() {
		for (String path : List.of("../x", "a/../../x", "/etc/x", "~/x", "a\\\\b", "C:/x", "a\\u0007b", " ")) {
			assertThat(failed("DRAFT_CODE", GOOD.replace("src/main/Booking.java", path))).as(path)
				.contains("SAFE_PATHS");
		}
		assertThat(failed("DRAFT_CODE", GOOD.replace("src/main/Booking.java", "p".repeat(201))))
			.contains("SAFE_PATHS", "SCHEMA_VALID");
		assertThat(failed("DRAFT_CODE", GOOD.replace("src/main/Booking.java", "a..b/c.txt"))).isEmpty();
	}

	@Test
	void wrongShapesFailTheSchemaCheck() {
		for (String bad : List.of(
				GOOD.replace("\"summary\":\"Drafted\"", "\"summary\":\"\""),
				GOOD.replace("\"summary\":\"Drafted\"", "\"summary\":7"),
				GOOD.replace("\"summary\":\"Drafted\"", "\"summary\":\"" + "s".repeat(2001) + "\""),
				GOOD.replace("\"plan\":[\"Add a route\"]", "\"plan\":\"Add a route\""),
				GOOD.replace("\"plan\":[\"Add a route\"]", "\"plan\":[" + "\"p\",".repeat(30) + "\"p\"]"),
				GOOD.replace("\"language\":\"java\",", "\"language\":\"java\",\"run\":true,"),
				GOOD.replace("\"met\":true", "\"met\":\"yes\""),
				GOOD.replace("\"tasks\":[]", "\"tasks\":[],\"approve\":true"),
				GOOD.replace("class Booking {}", "a\\u0000b"),
				GOOD.replace("\"testCases\":[]", "\"testCases\":[{\"title\":\"T\",\"steps\":[],\"expected\":\"\"}]"))) {
			assertThat(failed("DRAFT_CODE", bad)).as(bad).contains("SCHEMA_VALID");
			assertThatThrownBy(() -> validator.validate("DRAFT_CODE", read(bad)))
				.isInstanceOf(InvalidSubmissionException.class);
		}
		assertThatThrownBy(() -> validator.validate("DRAFT_CODE", read("[]")))
			.isInstanceOf(InvalidSubmissionException.class);
		assertThatThrownBy(() -> validator.validate("DRAFT_CODE", null))
			.isInstanceOf(InvalidSubmissionException.class);
	}

	@Test
	void eachKindNeedsItsSections() {
		String empty = GOOD.replace("\"plan\":[\"Add a route\"]", "\"plan\":[]");
		assertThat(failed("DRAFT_CODE", empty)).containsExactly("REQUIRED_SECTIONS");
		for (String kind : List.of("PLAN", "RELEASE_STEPS", "TEST_CASES", "DESIGN_NOTES", "DOCUMENT",
				"TASK_BREAKDOWN")) {
			assertThatThrownBy(() -> validator.validate(kind, read(empty))).as(kind)
				.isInstanceOf(InvalidSubmissionException.class);
		}
		validator.validate("PLAN", read(GOOD));
	}

	@Test
	void anOversizedSubmissionFailsTheSizeCheck() {
		String file = "{\"path\":\"a.txt\",\"language\":\"\",\"content\":\"" + "c".repeat(50_000) + "\"}";
		String big = GOOD.replace("\"files\":[", "\"files\":[" + (file + ",").repeat(7));

		assertThat(failed("DRAFT_CODE", big)).containsExactly("SIZE_LIMITS");
		assertThatThrownBy(() -> validator.validate("DRAFT_CODE", read(big)))
			.isInstanceOf(InvalidSubmissionException.class);
	}

	@Test
	void onlyTheContractsChecksRun() {
		TaskContract contract = contract("PLAN");

		assertThat(checks.run(contract, read(GOOD))).extracting(SubmissionChecks.CheckResult::name)
			.doesNotContain("SAFE_PATHS");
	}

	private List<String> failed(String kind, String content) {
		return checks.run(contract(kind), read(content))
			.stream()
			.filter(result -> !result.passed())
			.map(SubmissionChecks.CheckResult::name)
			.toList();
	}

	private JsonNode read(String content) {
		return json.readTree(content);
	}

	private static TaskContract contract(String kind) {
		List<String> names = new java.util.ArrayList<>(
				List.of("CRITERIA_ANSWERED", "SCHEMA_VALID", "REQUIRED_SECTIONS", "SIZE_LIMITS"));
		if (kind.equals("DRAFT_CODE")) {
			names.add("SAFE_PATHS");
		}
		return new TaskContract(UUID.randomUUID(), UUID.randomUUID(), 1, "Goal", List.of("Saved", "Numbered"),
				new ContractInputs(null, null, null, null), kind, names, UUID.randomUUID(), Instant.now());
	}

}
