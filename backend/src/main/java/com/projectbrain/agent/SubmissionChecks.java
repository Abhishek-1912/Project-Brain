package com.projectbrain.agent;

import java.util.List;
import java.util.Optional;
import java.util.regex.Pattern;

import com.projectbrain.task.api.TaskContract;
import org.springframework.stereotype.Component;
import tools.jackson.databind.JsonNode;

/**
 * The contract's checks. Nothing is run, so they look only at the written result. A failed check is shown to the
 * reviewer and does not hide the work.
 */
@Component
class SubmissionChecks {

	private static final Pattern DRIVE = Pattern.compile("^[A-Za-z]:.*");

	private final SubmissionValidator validator;

	SubmissionChecks(SubmissionValidator validator) {
		this.validator = validator;
	}

	List<CheckResult> run(TaskContract contract, JsonNode content) {
		return contract.checks().stream().map(name -> check(name, contract, content)).toList();
	}

	private CheckResult check(String name, TaskContract contract, JsonNode content) {
		return switch (name) {
			case "CRITERIA_ANSWERED" -> result(name, criteriaProblem(contract.acceptanceCriteria(), content),
					"Every acceptance criterion is answered once, in order.");
			case "SCHEMA_VALID" -> result(name, validator.schemaProblem(content), "The submission has the right shape.");
			case "REQUIRED_SECTIONS" -> result(name, validator.requiredProblem(contract.outputKind(), content),
					"Every required section is there.");
			case "SIZE_LIMITS" -> result(name, validator.sizeProblem(content), "The submission is within 300 KB.");
			case "SAFE_PATHS" -> result(name, pathProblem(content), "Every file path stays inside the project.");
			// The database allows only the names above.
			default -> new CheckResult(name, false, "This check is not known.");
		};
	}

	private static Optional<String> criteriaProblem(List<String> criteria, JsonNode content) {
		JsonNode answers = content.path("criteria");
		if (answers.size() != criteria.size()) {
			return Optional.of("There are " + answers.size() + " answers for " + criteria.size() + " criteria.");
		}
		for (int i = 0; i < criteria.size(); i++) {
			if (!criteria.get(i).strip().equals(answers.get(i).path("criterion").asString("").strip())) {
				return Optional.of("Answer " + (i + 1) + " is not about criterion " + (i + 1) + ".");
			}
		}
		return Optional.empty();
	}

	private static Optional<String> pathProblem(JsonNode content) {
		return content.path("files").valueStream().map(file -> file.path("path").asString("")).anyMatch(
				path -> !safe(path)) ? Optional.of("A file path is empty, too long, absolute or leaves the project.")
						: Optional.empty();
	}

	/** Relative, forward slashes only, and no step up to a parent folder. */
	private static boolean safe(String path) {
		return !path.isBlank() && path.length() <= 200 && !path.startsWith("/") && !path.startsWith("~")
				&& path.indexOf('\\') < 0 && !DRIVE.matcher(path).matches()
				&& path.chars().noneMatch(Character::isISOControl)
				&& List.of(path.split("/")).stream().noneMatch(part -> part.strip().equals(".."));
	}

	private static CheckResult result(String name, Optional<String> problem, String success) {
		return new CheckResult(name, problem.isEmpty(), problem.orElse(success));
	}

	record CheckResult(String name, boolean passed, String message) {
	}

}
