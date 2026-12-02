package com.projectbrain.requirement;

import java.nio.charset.StandardCharsets;
import java.security.MessageDigest;
import java.security.NoSuchAlgorithmException;
import java.util.HexFormat;
import java.util.List;
import java.util.UUID;

import org.springframework.jdbc.core.simple.JdbcClient;
import org.springframework.stereotype.Component;

/**
 * What a document run depends on, as one hash. A run with the same inputs as the last successful one would only
 * produce different wording, so the saved result is reused. Change a version here when its prompt changes.
 * Every method must run inside an organization transaction.
 */
@Component
class RunInputs {

	static final String ANALYSIS_VERSION = "analysis-v3";

	static final String REQUIREMENTS_VERSION = "requirements-v1";

	private final JdbcClient jdbc;

	RunInputs(JdbcClient jdbc) {
		this.jdbc = jdbc;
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
