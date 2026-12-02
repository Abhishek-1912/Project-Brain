package com.projectbrain.requirement;

import java.nio.charset.StandardCharsets;
import java.security.MessageDigest;
import java.security.NoSuchAlgorithmException;
import java.util.HexFormat;
import java.util.List;
import java.util.UUID;

import com.projectbrain.team.api.JobRoleLookup;
import org.springframework.jdbc.core.simple.JdbcClient;
import org.springframework.stereotype.Component;

/**
 * What a document run depends on, as one hash. A run with the same inputs as the last successful one would only
 * produce different wording, so the saved result is reused. Change a version here when its prompt changes.
 * Every method must run inside an organization transaction.
 */
@Component
class RunInputs {

	static final String ANALYSIS_VERSION = "analysis-v4";

	static final String REQUIREMENTS_VERSION = "requirements-v4";

	static final String STORIES_VERSION = "stories-v3";

	private final JdbcClient jdbc;

	private final JobRoleLookup jobRoles;

	RunInputs(JdbcClient jdbc, JobRoleLookup jobRoles) {
		this.jdbc = jdbc;
		this.jobRoles = jobRoles;
	}

	/**
	 * What stories are written from: the analysis, requirements, decisions, job roles and rejected drafts. Stories
	 * that were approved or edited since are left out, so reviewing does not make the same request look new.
	 */
	String stories(UUID orgId, UUID documentId) {
		List<String> rows = jdbc.sql("""
				SELECT 'A' || id::text FROM (SELECT id FROM brain.requirement_analyses
				    WHERE organization_id = :orgId AND document_id = :documentId
				    ORDER BY analysis_version DESC LIMIT 1) latest
				UNION ALL
				SELECT * FROM (SELECT 'R' || concat_ws(chr(31), code_number, title, description, category, module,
				        priority, status)
				    FROM brain.requirement_items
				    WHERE organization_id = :orgId AND document_id = :documentId AND status <> 'DISMISSED'
				    ORDER BY code_number) requirements
				UNION ALL
				SELECT * FROM (SELECT 'D' || concat_ws(chr(31), question_key, status, answer)
				    FROM brain.clarification_questions
				    WHERE organization_id = :orgId AND document_id = :documentId AND NOT superseded AND status <> 'OPEN'
				    ORDER BY question_key) decisions
				UNION ALL
				SELECT * FROM (SELECT 'X' || concat_ws(chr(31), s.id, r.comment)
				    FROM brain.story_drafts s
				    LEFT JOIN brain.story_reviews r ON r.organization_id = s.organization_id AND r.story_id = s.id
				        AND r.action = 'REJECTED'
				    WHERE s.organization_id = :orgId AND s.document_id = :documentId AND s.status = 'REJECTED'
				    ORDER BY s.id, r.comment) rejected
				""")
			.param("orgId", orgId)
			.param("documentId", documentId)
			.query(String.class)
			.list();
		return sha256(STORIES_VERSION + documentHash(orgId, documentId) + String.join("\u001e", rows) + "\u001d"
				+ String.join("\u001e", jobRoles.activeNames(orgId)));
	}

	/** The document, its requirement inventory and every decision made on its questions. */
	String analysis(UUID orgId, UUID documentId) {
		List<String> decisions = jdbc.sql("""
				SELECT question_key || chr(31) || status || chr(31) || COALESCE(answer, '') AS decision
				FROM brain.clarification_questions
				WHERE organization_id = :orgId AND document_id = :documentId AND NOT superseded AND status <> 'OPEN'
				ORDER BY question_key
				""")
			.param("orgId", orgId)
			.param("documentId", documentId)
			.query(String.class)
			.list();
		List<String> requirements = jdbc.sql("""
				SELECT code_number || chr(31) || title || chr(31) || status || chr(31) || COALESCE(question, '')
				FROM brain.requirement_items
				WHERE organization_id = :orgId AND document_id = :documentId AND status <> 'DISMISSED'
				ORDER BY code_number
				""")
			.param("orgId", orgId)
			.param("documentId", documentId)
			.query(String.class)
			.list();
		return sha256(ANALYSIS_VERSION + documentHash(orgId, documentId) + String.join("\u001e", decisions)
				+ "\u001d" + String.join("\u001e", requirements));
	}

	String requirements(UUID orgId, UUID documentId) {
		return sha256(REQUIREMENTS_VERSION + documentHash(orgId, documentId));
	}

	private String documentHash(UUID orgId, UUID documentId) {
		return jdbc.sql("SELECT sha256 FROM brain.requirement_documents WHERE organization_id = :orgId AND id = :id")
			.param("orgId", orgId)
			.param("id", documentId)
			.query(String.class)
			.single();
	}

	static String sha256(String value) {
		try {
			return HexFormat.of()
				.formatHex(MessageDigest.getInstance("SHA-256").digest(value.getBytes(StandardCharsets.UTF_8)));
		}
		catch (NoSuchAlgorithmException ex) {
			throw new IllegalStateException("SHA-256 is unavailable", ex);
		}
	}

}
