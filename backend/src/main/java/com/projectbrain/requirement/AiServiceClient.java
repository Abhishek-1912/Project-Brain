package com.projectbrain.requirement;

import java.util.List;

import tools.jackson.databind.JsonNode;

/** Private connection to the stateless Python AI service. */
public interface AiServiceClient {

	ExtractedText extract(String filename, String contentType, byte[] content);

	GeneratedResult analyze(String text, List<ClarificationAnswer> answers);

	/** Analysis that is told which questions the document already has, so they are not asked again. */
	default GeneratedResult analyze(String text, List<ClarificationAnswer> answers, List<String> alreadyAsked) {
		return analyze(text, answers);
	}

	/** Writes the stories for one module of the requirement inventory. */
	default GeneratedResult generateModuleStories(ModuleStoriesRequest request) {
		throw new UnsupportedOperationException();
	}

	/** An AI second look at new stories. Null when it is not available. */
	default GeneratedResult checkStories(StoryCheckRequest request) {
		return null;
	}

	record ReviewedStory(String key, String title, String iWant, List<String> acceptanceCriteria,
			List<String> requirementCodes) {
	}

	record StoryCheckRequest(List<ReviewedStory> stories, List<RequirementDetail> requirements) {
	}

	record RequirementDetail(String code, String title, String description, String priority) {
	}

	record ModuleStoriesRequest(String summary, String module, List<RequirementDetail> requirements,
			List<String> constraints, List<ClarificationAnswer> answers, List<String> activeJobRoles,
			List<String> rejectionComments, List<String> keptStoryTitles) {
	}

	/** Analysis that also looks for requirements contradicting each other. */
	default GeneratedResult analyze(String text, List<ClarificationAnswer> answers, List<String> alreadyAsked,
			List<RequirementSummary> requirements) {
		return analyze(text, answers, alreadyAsked);
	}

	record RequirementSummary(String code, String title, String description) {
	}

	/** The parts a large document is analyzed in. None when one ordinary request fits. No model is called. */
	default AnalysisParts analysisParts(String text, List<RequirementSummary> requirements) {
		return new AnalysisParts(List.of(), "");
	}

	default GeneratedResult analyzePart(String text, int part, int total, List<ClarificationAnswer> answers) {
		throw new UnsupportedOperationException("Analysis in parts is not available in this client");
	}

	default GeneratedResult combineAnalysis(List<JsonNode> parts, List<ClarificationAnswer> answers,
			List<String> alreadyAsked, List<RequirementSummary> requirements) {
		throw new UnsupportedOperationException("Analysis in parts is not available in this client");
	}

	record AnalysisParts(List<String> parts, String promptVersion) {
	}

	/** Runs one architecture step. Null fields are left out of the request, because the service rejects extras. */
	default GeneratedResult architectureStep(String step, ArchitectureStepRequest request) {
		throw new UnsupportedOperationException("Architecture steps are not available in this client");
	}

	/** Splits a document into ordered parts of numbered lines. No model is called. */
	default RequirementChunks requirementChunks(String text) {
		throw new UnsupportedOperationException("Requirement extraction is not available in this client");
	}

	default GeneratedResult extractRequirements(JsonNode lines) {
		throw new UnsupportedOperationException("Requirement extraction is not available in this client");
	}

	record RequirementChunks(JsonNode chunks, String promptVersion) {
	}

	record ArchitectureStoryInput(String key, String title, String asA, String iWant, String soThat,
			List<String> acceptanceCriteria, String priority) {
	}

	record ArchitectureStepRequest(List<ArchitectureStoryInput> stories, JsonNode startingPoint, JsonNode overview,
			JsonNode dataModel, List<String> constraints) {
	}

	record ExtractedText(String text, int characters) {
	}

	record ClarificationAnswer(String question, String answer) {
	}

	record AiUsage(String provider, String model, String promptVersion, int inputTokens, int outputTokens) {
	}

	record GeneratedResult(JsonNode result, AiUsage usage) {
	}

}
