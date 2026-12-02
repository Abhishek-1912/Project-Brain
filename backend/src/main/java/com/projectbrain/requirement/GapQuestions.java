package com.projectbrain.requirement;

import java.util.ArrayList;
import java.util.HashSet;
import java.util.List;
import java.util.Set;

import tools.jackson.databind.JsonNode;

/**
 * Turns one analysis result into the questions it raises. A gap from the fixed checklist, a contradiction and an
 * unclear requirement each get a key that stays the same however the question is worded.
 */
final class GapQuestions {

	private static final int MAX_CHARS = 1000;

	private static final Set<String> VERDICTS = Set.of("STATED", "GAP", "NOT_APPLICABLE");

	private GapQuestions() {
	}

	record Gap(String key, String question, String reason, String category, boolean essential, String requirementCode,
			List<String> choices) {
	}

	/** An unclear requirement of the inventory. */
	record Unclear(String code, String title, String question) {
	}

	static List<Gap> from(JsonNode generated, String evidence, List<Unclear> unclear) {
		List<Gap> gaps = new ArrayList<>();
		Set<String> items = new HashSet<>();
		for (JsonNode decision : generated.path("decisions")) {
			String item = text(decision, "item");
			String verdict = text(decision, "verdict");
			if (!VERDICTS.contains(verdict) || !items.add(item)) {
				throw new InvalidAiOutputException();
			}
			String reason = text(decision, "reason");
			String question = null;
			if ("GAP".equals(verdict)) {
				question = text(decision, "question");
			}
			else if ("STATED".equals(verdict)
					&& !QuoteVerifier.isVerified(decision.path("sourceQuote").asString(""), evidence)) {
				// The quote that was meant to prove it is not there, so a person has to say.
				question = limit("Please confirm this decision, which the document may not state: " + reason);
			}
			if (question != null) {
				gaps.add(new Gap("DECISION:" + item, question, reason, decision.path("category").asString(null),
						decision.path("essential").asBoolean(false), null, choices(decision)));
			}
		}
		for (JsonNode conflict : generated.path("conflicts")) {
			String first = text(conflict, "first");
			String second = text(conflict, "second");
			if (first.compareTo(second) > 0) {
				String swap = first;
				first = second;
				second = swap;
			}
			gaps.add(new Gap("CONFLICT:" + first + ":" + second, text(conflict, "question"), text(conflict, "reason"),
					"Conflict", true, first, List.of()));
		}
		for (Unclear item : unclear) {
			gaps.add(new Gap("UNCLEAR:" + item.code(), limit(item.question()),
					limit(item.code() + " “" + item.title() + "” is unclear."), "Unclear requirement", false,
					item.code(), List.of()));
		}
		for (JsonNode question : generated.path("questions")) {
			String asked = text(question, "question");
			gaps.add(new Gap(QuestionKeys.key(asked), asked, text(question, "reason"), null, false, null, List.of()));
		}
		return gaps;
	}

	private static String text(JsonNode node, String field) {
		JsonNode value = node.get(field);
		if (value == null || !value.isString() || value.asString().isBlank()
				|| value.asString().strip().length() > MAX_CHARS) {
			throw new InvalidAiOutputException();
		}
		return value.asString().strip();
	}

	private static List<String> choices(JsonNode decision) {
		List<String> result = new ArrayList<>();
		for (JsonNode choice : decision.path("choices")) {
			if (choice.isString() && !choice.asString().isBlank() && result.size() < 5) {
				result.add(limit(choice.asString().strip()));
			}
		}
		return result;
	}

	private static String limit(String value) {
		return value.length() <= MAX_CHARS ? value : value.substring(0, MAX_CHARS);
	}

}
