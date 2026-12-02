package com.projectbrain.requirement;

import java.sql.Types;
import java.time.OffsetDateTime;
import java.util.ArrayList;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.Optional;
import java.util.UUID;

import com.projectbrain.organization.api.OrgTx;
import com.projectbrain.organization.api.Permission;
import com.projectbrain.requirement.AiRunStore.RunView;
import com.projectbrain.requirement.AiServiceClient.ClarificationAnswer;
import com.projectbrain.requirement.AiServiceClient.RequirementSummary;
import com.projectbrain.requirement.GapQuestions.Gap;
import com.projectbrain.requirement.GapQuestions.Unclear;
import com.projectbrain.shared.web.ConflictException;
import com.projectbrain.shared.web.NotFoundException;
import org.springframework.jdbc.core.simple.JdbcClient;
import org.springframework.stereotype.Service;
import tools.jackson.databind.JsonNode;
import tools.jackson.databind.json.JsonMapper;
import tools.jackson.databind.node.ObjectNode;

@Service
class AnalysisService {

	private static final int MAX_ANSWERS = 30;

	private static final int MAX_ASKED = 200;

	private static final int MAX_QUESTION_CHARS = 1000;

	private static final List<String> SOURCED_SECTIONS = List.of("features", "users");

	private static final List<String> OPTIONAL_QUOTE_SECTIONS = List.of("gaps", "risks");

	private final OrgTx orgTx;

	private final JdbcClient jdbc;

	private final AiRunStore runStore;

	private final JsonMapper json;

	private final RunInputs inputs;

	AnalysisService(OrgTx orgTx, JdbcClient jdbc, AiRunStore runStore, JsonMapper json, RunInputs inputs) {
		this.inputs = inputs;
		this.orgTx = orgTx;
		this.jdbc = jdbc;
		this.runStore = runStore;
		this.json = json;
	}

	AnalysisResponse latest(UUID orgId, UUID documentId) {
		return orgTx.inOrg(orgId, Permission.VIEW, () -> {
			requireDocument(orgId, documentId);
			Optional<AnalysisView> analysis = jdbc.sql("""
					SELECT id, analysis_version, result::text AS result, created_at
					FROM brain.requirement_analyses
					WHERE organization_id = :orgId AND document_id = :documentId
					ORDER BY analysis_version DESC
					LIMIT 1
					""")
				.param("orgId", orgId)
				.param("documentId", documentId)
				.query((row, rowNumber) -> new AnalysisView(row.getObject("id", UUID.class),
						row.getInt("analysis_version"), json.readTree(row.getString("result")),
						row.getObject("created_at", OffsetDateTime.class)))
				.optional();
			List<QuestionView> questions = questions(orgId, documentId);
			int added = analysis.map(found -> addedBy(orgId, found.id())).orElse(0);
			boolean documentChanged = analysis.map(found -> olderThanDocument(orgId, found.id())).orElse(false);
			return new AnalysisResponse(analysis.orElse(null), questions, added, documentChanged,
					runStore.latest(orgId, documentId, "ANALYSIS").orElse(null),
					runStore.latest(orgId, documentId, "STORIES").orElse(null));
		});
	}

	/** Must run inside an organization transaction. */
	AnalysisInput loadInput(UUID orgId, UUID documentId) {
		String text = documentText(orgId, documentId);
		Map<String, String> answers = new LinkedHashMap<>();
		jdbc.sql("""
				SELECT q.question, q.answer
				FROM brain.clarification_questions q
				JOIN brain.requirement_analyses a ON a.organization_id = q.organization_id AND a.id = q.analysis_id
				WHERE q.organization_id = :orgId AND a.document_id = :documentId AND q.status = 'ANSWERED'
				  AND NOT q.superseded
				ORDER BY q.answered_at DESC, a.analysis_version DESC, q.position
				""")
			.param("orgId", orgId)
			.param("documentId", documentId)
			.query((row, rowNumber) -> Map.entry(row.getString("question"), row.getString("answer")))
			.list()
			.forEach(entry -> answers.putIfAbsent(entry.getKey(), entry.getValue()));
		List<ClarificationAnswer> limited = answers.entrySet()
			.stream()
			.limit(MAX_ANSWERS)
			.map(entry -> new ClarificationAnswer(entry.getKey(), entry.getValue()))
			.toList();
		List<String> asked = questions(orgId, documentId).stream().map(QuestionView::question).limit(MAX_ASKED).toList();
		List<RequirementSummary> requirements = jdbc.sql("""
				SELECT code_number, title, left(description, 200) AS description FROM brain.requirement_items
				WHERE organization_id = :orgId AND document_id = :documentId AND status <> 'DISMISSED'
				ORDER BY code_number
				LIMIT 200
				""")
			.param("orgId", orgId)
			.param("documentId", documentId)
			.query((row, rowNumber) -> new RequirementSummary(RequirementInventoryService.code(row.getInt("code_number")),
					row.getString("title"), row.getString("description")))
			.list();
		return new AnalysisInput(text, limited, asked, requirements, inputs.analysis(orgId, documentId));
	}

	/** Must run inside an organization transaction, so a bad result saves nothing. */
	void save(UUID orgId, UUID documentId, UUID runId, UUID actor, JsonNode generated) {
		validate(generated);
		String text = documentText(orgId, documentId);
		ObjectNode result = withVerifiedQuotes(generated, text);
		// An answer the team gave settles a decision as well as the document does.
		String evidence = text + "\n" + String.join("\n", jdbc.sql("""
				SELECT answer FROM brain.clarification_questions
				WHERE organization_id = :orgId AND document_id = :documentId AND status = 'ANSWERED' AND NOT superseded
				""")
			.param("orgId", orgId)
			.param("documentId", documentId)
			.query(String.class)
			.list());
		List<Gap> gaps = GapQuestions.from(generated, evidence, unclear(orgId, documentId));
		int version = jdbc.sql("""
				SELECT COALESCE(MAX(analysis_version), 0) + 1 FROM brain.requirement_analyses
				WHERE organization_id = :orgId AND document_id = :documentId
				""")
			.param("orgId", orgId)
			.param("documentId", documentId)
			.query(Integer.class)
			.single();
		UUID analysisId = UUID.randomUUID();
		jdbc.sql("""
				INSERT INTO brain.requirement_analyses
				    (id, organization_id, document_id, analysis_version, ai_run_id, result, created_by, document_version)
				SELECT :id, :orgId, :documentId, :version, :runId, CAST(:result AS jsonb), :actor, version_number
				FROM brain.requirement_documents WHERE organization_id = :orgId AND id = :documentId
				""")
			.param("id", analysisId)
			.param("orgId", orgId)
			.param("documentId", documentId)
			.param("version", version)
			.param("runId", runId)
			.param("result", json.writeValueAsString(result))
			.param("actor", actor)
			.update();
		// Questions already on the document keep their row, answer and status. Only new ones are added.
		List<String> keys = new ArrayList<>();
		List<String> wordings = new ArrayList<>();
		for (QuestionView existing : questions(orgId, documentId)) {
			wordings.add(QuestionKeys.key(existing.question()));
		}
		keys.addAll(jdbc.sql("""
				SELECT question_key FROM brain.clarification_questions
				WHERE organization_id = :orgId AND document_id = :documentId AND NOT superseded
				""")
			.param("orgId", orgId)
			.param("documentId", documentId)
			.query(String.class)
			.list());
		int position = 0;
		for (Gap gap : gaps) {
			String wording = QuestionKeys.key(gap.question());
			if (keys.contains(gap.key()) || QuestionKeys.alreadyAsked(wording, wordings)) {
				continue;
			}
			keys.add(gap.key());
			wordings.add(wording);
			jdbc.sql("""
					INSERT INTO brain.clarification_questions
					    (id, organization_id, analysis_id, document_id, question_key, position, question, reason,
					     category, essential, requirement_code, choices)
					VALUES (:id, :orgId, :analysisId, :documentId, :key, :position, :question, :reason,
					     :category, :essential, :requirementCode, CAST(:choices AS jsonb))
					""")
				.param("id", UUID.randomUUID())
				.param("orgId", orgId)
				.param("analysisId", analysisId)
				.param("documentId", documentId)
				.param("key", gap.key())
				.param("position", position++)
				.param("question", gap.question())
				.param("reason", gap.reason())
				.param("category", gap.category(), Types.VARCHAR)
				.param("essential", gap.essential())
				.param("requirementCode", gap.requirementCode(), Types.VARCHAR)
				.param("choices", json.writeValueAsString(gap.choices()))
				.update();
		}
	}

	private List<Unclear> unclear(UUID orgId, UUID documentId) {
		return jdbc.sql("""
				SELECT code_number, title, question FROM brain.requirement_items
				WHERE organization_id = :orgId AND document_id = :documentId AND status = 'NEEDS_CLARIFICATION'
				  AND btrim(COALESCE(question, '')) <> ''
				ORDER BY code_number
				""")
			.param("orgId", orgId)
			.param("documentId", documentId)
			.query((row, rowNumber) -> new Unclear(RequirementInventoryService.code(row.getInt("code_number")),
					row.getString("title"), row.getString("question")))
			.list();
	}

	private boolean olderThanDocument(UUID orgId, UUID analysisId) {
		return jdbc.sql("""
				SELECT a.document_version < d.version_number
				FROM brain.requirement_analyses a
				JOIN brain.requirement_documents d ON d.organization_id = a.organization_id AND d.id = a.document_id
				WHERE a.organization_id = :orgId AND a.id = :id
				""")
			.param("orgId", orgId)
			.param("id", analysisId)
			.query(Boolean.class)
			.single();
	}

	private int addedBy(UUID orgId, UUID analysisId) {
		return jdbc.sql("""
				SELECT count(*) FROM brain.clarification_questions
				WHERE organization_id = :orgId AND analysis_id = :analysisId
				""")
			.param("orgId", orgId)
			.param("analysisId", analysisId)
			.query(Integer.class)
			.single();
	}

	private List<QuestionView> questions(UUID orgId, UUID documentId) {
		return jdbc.sql("""
				SELECT q.id, q.position, q.question, q.reason, q.status, q.answer, q.version, q.category, q.essential,
				       q.requirement_code, q.needs_confirmation, q.choices::text AS choices
				FROM brain.clarification_questions q
				JOIN brain.requirement_analyses a ON a.organization_id = q.organization_id AND a.id = q.analysis_id
				WHERE q.organization_id = :orgId AND q.document_id = :documentId AND NOT q.superseded
				ORDER BY q.essential DESC, a.analysis_version, q.position
				""")
			.param("orgId", orgId)
			.param("documentId", documentId)
			.query((row, rowNumber) -> new QuestionView(row.getObject("id", UUID.class), row.getInt("position"),
					row.getString("question"), row.getString("reason"), row.getString("status"),
					row.getString("answer"), row.getLong("version"), row.getString("category"),
					row.getBoolean("essential"), row.getString("requirement_code"),
					row.getBoolean("needs_confirmation"), json.readTree(row.getString("choices"))))
			.list();
	}

	/** Must run inside an organization transaction. Returns the latest analysis in the AI service's input format. */
	StoryBasis storyBasis(UUID orgId, UUID documentId) {
		return jdbc.sql("""
				SELECT id, result::text AS result FROM brain.requirement_analyses
				WHERE organization_id = :orgId AND document_id = :documentId
				ORDER BY analysis_version DESC
				LIMIT 1
				""")
			.param("orgId", orgId)
			.param("documentId", documentId)
			.query((row, rowNumber) -> {
				UUID id = row.getObject("id", UUID.class);
				return new StoryBasis(id, forAiService(orgId, documentId, json.readTree(row.getString("result"))));
			})
			.optional()
			.orElseThrow(() -> new ConflictException("Analyze the document before generating stories."));
	}

	private JsonNode forAiService(UUID orgId, UUID documentId, JsonNode stored) {
		ObjectNode payload = (ObjectNode) stored.deepCopy();
		for (String section : List.of("features", "users", "gaps", "risks")) {
			for (JsonNode item : payload.get(section)) {
				((ObjectNode) item).remove("sourceVerified");
			}
		}
		payload.remove(List.of("decisions", "conflicts"));
		var questions = payload.putArray("questions");
		for (QuestionView question : questions(orgId, documentId).stream().limit(MAX_ANSWERS).toList()) {
			questions.addObject().put("question", question.question()).put("reason", question.reason());
		}
		return payload;
	}

	void requireDocument(UUID orgId, UUID documentId) {
		boolean exists = jdbc.sql("""
				SELECT EXISTS (
				    SELECT 1 FROM brain.requirement_documents WHERE organization_id = :orgId AND id = :id
				)
				""")
			.param("orgId", orgId)
			.param("id", documentId)
			.query(Boolean.class)
			.single();
		if (!exists) {
			throw new NotFoundException("Requirement document not found.");
		}
	}

	private String documentText(UUID orgId, UUID documentId) {
		return jdbc.sql("""
				SELECT extracted_text FROM brain.requirement_documents
				WHERE organization_id = :orgId AND id = :id
				""")
			.param("orgId", orgId)
			.param("id", documentId)
			.query(String.class)
			.optional()
			.orElseThrow(() -> new NotFoundException("Requirement document not found."));
	}

	private static void validate(JsonNode generated) {
		if (generated == null || !generated.isObject() || !isText(generated.get("summary"))) {
			throw new InvalidAiOutputException();
		}
		List<String> sections = new ArrayList<>(SOURCED_SECTIONS);
		sections.addAll(OPTIONAL_QUOTE_SECTIONS);
		for (String section : sections) {
			JsonNode items = generated.get(section);
			if (items == null || !items.isArray()) {
				throw new InvalidAiOutputException();
			}
			for (JsonNode item : items) {
				if (!item.isObject() || !isText(item.get("text"))) {
					throw new InvalidAiOutputException();
				}
			}
		}
		JsonNode questions = generated.get("questions");
		if (questions == null || !questions.isArray()) {
			throw new InvalidAiOutputException();
		}
		for (JsonNode question : questions) {
			if (!question.isObject() || !isQuestionText(question.get("question"))
					|| !isQuestionText(question.get("reason"))) {
				throw new InvalidAiOutputException();
			}
		}
	}

	private static boolean isText(JsonNode node) {
		return node != null && node.isString() && !node.asString().isBlank();
	}

	private static boolean isQuestionText(JsonNode node) {
		return isText(node) && node.asString().strip().length() <= MAX_QUESTION_CHARS;
	}

	/** Our own check replaces anything the model claimed about its quotes. */
	private static ObjectNode withVerifiedQuotes(JsonNode generated, String documentText) {
		ObjectNode result = (ObjectNode) generated.deepCopy();
		result.remove("questions");
		for (String section : SOURCED_SECTIONS) {
			for (JsonNode item : result.get(section)) {
				ObjectNode object = (ObjectNode) item;
				object.put("sourceVerified", QuoteVerifier.isVerified(quote(object), documentText));
			}
		}
		for (String section : OPTIONAL_QUOTE_SECTIONS) {
			for (JsonNode item : result.get(section)) {
				ObjectNode object = (ObjectNode) item;
				object.remove("sourceVerified");
				String quote = quote(object);
				if (quote != null) {
					object.put("sourceVerified", QuoteVerifier.isVerified(quote, documentText));
				}
			}
		}
		return result;
	}

	private static String quote(JsonNode item) {
		JsonNode quote = item.get("sourceQuote");
		return quote != null && quote.isString() ? quote.asString() : null;
	}

	record AnalysisInput(String text, List<ClarificationAnswer> answers, List<String> alreadyAsked,
			List<RequirementSummary> requirements, String fingerprint) {
	}

	record StoryBasis(UUID analysisId, JsonNode analysis) {
	}

	record AnalysisView(UUID id, int version, JsonNode result, OffsetDateTime createdAt) {
	}

	record QuestionView(UUID id, int position, String question, String reason, String status, String answer,
			long version, String category, boolean essential, String requirementCode,
			boolean needsConfirmation, JsonNode choices) {
	}

	record AnalysisResponse(AnalysisView analysis, List<QuestionView> questions, int newQuestions, boolean documentChanged,
			RunView latestRun,
			RunView latestStoryRun) {
	}

}
