package com.projectbrain.requirement;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;

import java.util.List;

import com.projectbrain.requirement.GapQuestions.Gap;
import com.projectbrain.requirement.GapQuestions.Unclear;
import org.junit.jupiter.api.Test;
import tools.jackson.databind.json.JsonMapper;

class GapQuestionsTest {

	private final JsonMapper json = JsonMapper.builder().build();

	@Test
	void conflictsAndUnclearRequirementsGetStableKeys() {
		var gaps = GapQuestions.from(json.readTree("""
				{"conflicts": [{"first": "REQ-009", "second": "REQ-002", "question": "Which?", "reason": "Differ."}],
				 "questions": []}
				"""), "", List.of(new Unclear("REQ-004", "Uploads", "Which file types?")));

		assertThat(gaps).extracting(Gap::key).containsExactly("CONFLICT:REQ-002:REQ-009", "UNCLEAR:REQ-004");
		assertThat(gaps).extracting(Gap::requirementCode).containsExactly("REQ-002", "REQ-004");
	}

	@Test
	void aStatedDecisionWithoutARealQuoteIsAskedAbout() {
		var result = json.readTree("""
				{"decisions": [
				  {"item": "DATABASE", "verdict": "STATED", "reason": "Postgres.", "sourceQuote": "uses PostgreSQL"},
				  {"item": "EMAIL", "verdict": "STATED", "reason": "Resend.", "sourceQuote": "mail goes via Resend"}],
				 "questions": []}
				""");

		var gaps = GapQuestions.from(result, "The app uses PostgreSQL.", List.of());

		assertThat(gaps).extracting(Gap::key).containsExactly("DECISION:EMAIL");
	}

	@Test
	void twoVerdictsForOneItemAreRefused() {
		var result = json.readTree("""
				{"decisions": [{"item": "SEO", "verdict": "NOT_APPLICABLE", "reason": "a"},
				  {"item": "SEO", "verdict": "NOT_APPLICABLE", "reason": "b"}], "questions": []}
				""");

		assertThatThrownBy(() -> GapQuestions.from(result, "", List.of())).isInstanceOf(InvalidAiOutputException.class);
	}

}
