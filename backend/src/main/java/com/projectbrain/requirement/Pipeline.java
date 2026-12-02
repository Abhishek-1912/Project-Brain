package com.projectbrain.requirement;

import java.util.ArrayList;
import java.util.HashSet;
import java.util.List;
import java.util.Set;
import java.util.UUID;

import com.projectbrain.shared.web.ConflictException;
import org.springframework.jdbc.core.simple.JdbcClient;
import org.springframework.stereotype.Component;

/**
 * The order of work on a requirement document. Each stage's state is worked out from saved data, so it cannot drift,
 * and a run is refused until the stages before it are done. Every method must run inside an organization transaction.
 */
@Component
class Pipeline {

	private final JdbcClient jdbc;

	private final AiRunStore runs;

	Pipeline(JdbcClient jdbc, AiRunStore runs) {
		this.jdbc = jdbc;
		this.runs = runs;
	}

	/**
	 * Requirements whose question was answered or marked not needed. They are no longer unclear. Computed rather than
	 * stored, so questions answered before this rule count too.
	 */
	static Set<String> settled(JdbcClient jdbc, UUID orgId, UUID documentId) {
		return new HashSet<>(jdbc.sql("""
				SELECT requirement_code FROM brain.clarification_questions
				WHERE organization_id = :orgId AND document_id = :documentId AND NOT superseded
				  AND question_key LIKE 'UNCLEAR:%' AND status <> 'OPEN' AND requirement_code IS NOT NULL
				""")
			.param("orgId", orgId)
			.param("documentId", documentId)
			.query(String.class)
			.list());
	}

	static String status(String stored, String code, Set<String> settled) {
		return "NEEDS_CLARIFICATION".equals(stored) && settled.contains(code) ? "EXTRACTED" : stored;
	}

	View view(UUID orgId, UUID documentId) {
		Facts facts = facts(orgId, documentId);
		return new View(List.of(
				stage("REQUIREMENTS", null, active(orgId, documentId, "REQUIREMENTS"), facts.requirementsCurrent(),
						failed(orgId, documentId, "REQUIREMENTS"),
						facts.requirementsVersion() == null ? null : "The document changed. Extract requirements again."),
				stage("ANALYSIS", requirementsBlocker(facts), active(orgId, documentId, "ANALYSIS"),
						facts.analysisCurrent(), failed(orgId, documentId, "ANALYSIS"),
						facts.analysisVersion() == null ? null : "The document changed. Analyze it again."),
				decisions(facts),
				stage("STORIES", storiesBlocker(facts), active(orgId, documentId, "STORIES"), facts.stories() > 0,
						failed(orgId, documentId, "STORIES"), null)),
				facts.unresolved());
	}

	void requireReady(UUID orgId, UUID documentId, String runType) {
		Facts facts = facts(orgId, documentId);
		String blocker = switch (runType) {
			case "ANALYSIS" -> requirementsBlocker(facts);
			case "STORIES" -> storiesBlocker(facts);
			default -> null;
		};
		if (blocker != null) {
			throw new ConflictException(blocker);
		}
	}

	private static Stage stage(String name, String blocker, boolean running, boolean done, boolean failed,
			String readyReason) {
		if (running) {
			return new Stage(name, "RUNNING", null);
		}
		if (blocker != null) {
			return new Stage(name, "BLOCKED", blocker);
		}
		if (done) {
			return new Stage(name, "DONE", null);
		}
		return failed ? new Stage(name, "FAILED", null) : new Stage(name, "READY", readyReason);
	}

	private static Stage decisions(Facts facts) {
		if (!facts.analysisCurrent()) {
			return new Stage("DECISIONS", "BLOCKED", "Analyze the document first.");
		}
		return facts.openEssential() == 0 ? new Stage("DECISIONS", "DONE", null)
				: new Stage("DECISIONS", "READY", openEssential(facts));
	}

	private static String requirementsBlocker(Facts facts) {
		if (facts.requirementsVersion() == null) {
			return "Extract requirements first.";
		}
		return facts.requirementsCurrent() ? null : "The document changed. Extract requirements again first.";
	}

	private static String storiesBlocker(Facts facts) {
		String earlier = requirementsBlocker(facts);
		if (earlier != null) {
			return earlier;
		}
		if (facts.analysisVersion() == null) {
			return "Analyze the document first.";
		}
		if (!facts.analysisCurrent()) {
			return "The document changed. Analyze it again first.";
		}
		if (facts.openEssential() > 0) {
			return openEssential(facts);
		}
		if (facts.ready() > 0) {
			return null;
		}
		return facts.unresolved().isEmpty() ? "There is no requirement to write stories from."
				: "No requirement is ready for stories. Answer or edit the unclear ones: "
						+ String.join(", ", facts.unresolved().stream().limit(10).toList()) + ".";
	}

	private static String openEssential(Facts facts) {
		return facts.openEssential() == 1 ? "1 essential question needs an answer or Not needed."
				: facts.openEssential() + " essential questions need an answer or Not needed.";
	}

	private boolean active(UUID orgId, UUID documentId, String runType) {
		return runs.latest(orgId, documentId, runType)
			.map(run -> "QUEUED".equals(run.status()) || "RUNNING".equals(run.status()))
			.orElse(false);
	}

	private boolean failed(UUID orgId, UUID documentId, String runType) {
		return runs.latest(orgId, documentId, runType).map(run -> "FAILED".equals(run.status())).orElse(false);
	}

	private Facts facts(UUID orgId, UUID documentId) {
		record Versions(int document, Integer requirements, Integer analysis, int openEssential, int stories) {
		}
		Versions versions = jdbc.sql("""
				SELECT d.version_number,
				       (SELECT c.document_version FROM brain.requirement_checklists c
				        WHERE c.organization_id = d.organization_id AND c.document_id = d.id) AS requirements_version,
				       (SELECT a.document_version FROM brain.requirement_analyses a
				        WHERE a.organization_id = d.organization_id AND a.document_id = d.id
				        ORDER BY a.analysis_version DESC LIMIT 1) AS analysis_version,
				       (SELECT count(*) FROM brain.clarification_questions q
				        WHERE q.organization_id = d.organization_id AND q.document_id = d.id AND NOT q.superseded
				          AND q.essential AND q.status = 'OPEN') AS open_essential,
				       (SELECT count(*) FROM brain.story_drafts s
				        WHERE s.organization_id = d.organization_id AND s.document_id = d.id) AS stories
				FROM brain.requirement_documents d
				WHERE d.organization_id = :orgId AND d.id = :documentId
				""")
			.param("orgId", orgId)
			.param("documentId", documentId)
			.query((row, rowNumber) -> new Versions(row.getInt("version_number"),
					row.getObject("requirements_version", Integer.class),
					row.getObject("analysis_version", Integer.class), row.getInt("open_essential"),
					row.getInt("stories")))
			.single();
		Set<String> settled = settled(jdbc, orgId, documentId);
		List<String> unresolved = new ArrayList<>();
		int[] ready = { 0 };
		jdbc.sql("""
				SELECT code_number, status FROM brain.requirement_items
				WHERE organization_id = :orgId AND document_id = :documentId AND status <> 'DISMISSED'
				  AND category <> 'CONSTRAINT'
				ORDER BY code_number
				""")
			.param("orgId", orgId)
			.param("documentId", documentId)
			.query((row, rowNumber) -> {
				String code = RequirementInventoryService.code(row.getInt("code_number"));
				if ("NEEDS_CLARIFICATION".equals(status(row.getString("status"), code, settled))) {
					unresolved.add(code);
				}
				else {
					ready[0]++;
				}
				return code;
			})
			.list();
		return new Facts(versions.document(), versions.requirements(), versions.analysis(), versions.openEssential(),
				versions.stories(), ready[0], unresolved);
	}

	private record Facts(int documentVersion, Integer requirementsVersion, Integer analysisVersion, int openEssential,
			int stories, int ready, List<String> unresolved) {

		boolean requirementsCurrent() {
			return requirementsVersion != null && requirementsVersion >= documentVersion;
		}

		boolean analysisCurrent() {
			return analysisVersion != null && analysisVersion >= documentVersion;
		}

	}

	/** state is DONE, READY, BLOCKED, RUNNING or FAILED. */
	record Stage(String stage, String state, String reason) {
	}

	record View(List<Stage> stages, List<String> unresolvedRequirements) {
	}

}
