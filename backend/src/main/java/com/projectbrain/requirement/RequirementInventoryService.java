package com.projectbrain.requirement;

import java.sql.Types;
import java.time.OffsetDateTime;
import java.util.ArrayList;
import java.util.HashMap;
import java.util.HashSet;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Locale;
import java.util.Map;
import java.util.Set;
import java.util.TreeSet;
import java.util.UUID;

import com.projectbrain.audit.api.AuditLog;
import com.projectbrain.identity.api.CurrentUserProvider;
import com.projectbrain.organization.api.OrgTx;
import com.projectbrain.plans.api.OrganizationAccess;
import com.projectbrain.organization.api.Permission;
import com.projectbrain.shared.web.ConflictException;
import com.projectbrain.shared.web.NotFoundException;
import com.projectbrain.shared.web.UnprocessableException;
import org.springframework.jdbc.core.RowMapper;
import org.springframework.jdbc.core.simple.JdbcClient;
import org.springframework.stereotype.Service;
import tools.jackson.databind.JsonNode;
import tools.jackson.databind.json.JsonMapper;
import tools.jackson.databind.node.ArrayNode;

@Service
class RequirementInventoryService {

	private static final Set<String> CATEGORIES = Set.of("FUNCTIONAL", "NON_FUNCTIONAL", "FRONTEND", "BACKEND",
			"DATABASE", "AUTH", "API", "INTEGRATION", "MEDIA", "DEPLOYMENT", "TESTING", "CONSTRAINT");

	private static final Set<String> PRIORITIES = Set.of("LOW", "MEDIUM", "HIGH", "URGENT");

	private static final int MAX_ITEMS = 1000;

	private static final int MAX_SOURCE = 2000;

	private static final String COLUMNS = """
			id, document_id, code_number, title, description, category, module, priority, section, source_text,
			line_refs::text AS line_refs, status, question, edited, updated_at, version, source_changed
			""";

	private final OrgTx orgTx;

	private final JdbcClient jdbc;

	private final AnalysisService analyses;

	private final AiRunStore runs;

	private final RequirementAccess access;

	private final OrganizationAccess orgAccess;

	private final CurrentUserProvider currentUser;

	private final AuditLog auditLog;

	private final JsonMapper json;

	private final RowMapper<ItemView> mapper;

	RequirementInventoryService(OrgTx orgTx, JdbcClient jdbc, AnalysisService analyses, AiRunStore runs,
			RequirementAccess access, OrganizationAccess orgAccess, CurrentUserProvider currentUser, AuditLog auditLog,
			JsonMapper json) {
		this.orgTx = orgTx;
		this.jdbc = jdbc;
		this.analyses = analyses;
		this.runs = runs;
		this.access = access;
		this.orgAccess = orgAccess;
		this.currentUser = currentUser;
		this.auditLog = auditLog;
		this.json = json;
		this.mapper = (row, rowNumber) -> new ItemView(row.getObject("id", UUID.class),
				row.getObject("document_id", UUID.class), code(row.getInt("code_number")), row.getString("title"),
				row.getString("description"), row.getString("category"), row.getString("module"),
				row.getString("priority"), row.getString("section"), row.getString("source_text"),
				json.readTree(row.getString("line_refs")), row.getString("status"), row.getString("question"),
				row.getBoolean("edited"), row.getObject("updated_at", OffsetDateTime.class), row.getLong("version"),
				row.getBoolean("source_changed"));
	}

	InventoryView get(UUID orgId, UUID documentId) {
		return orgTx.inOrg(orgId, Permission.VIEW, () -> {
			analyses.requireDocument(orgId, documentId);
			Set<String> settled = Pipeline.settled(jdbc, orgId, documentId);
			List<ItemView> items = items(orgId, documentId).stream().map(item -> item.settledBy(settled)).toList();
			Set<Integer> claimed = new HashSet<>();
			items.forEach(item -> item.lineRefs().forEach(ref -> claimed.add(ref.asInt())));
			List<LineView> unclaimed = new ArrayList<>();
			var checklist = jdbc.sql("""
					SELECT lines::text AS lines, created_at FROM brain.requirement_checklists
					WHERE organization_id = :orgId AND document_id = :documentId
					""")
				.param("orgId", orgId)
				.param("documentId", documentId)
				.query((row, rowNumber) -> new Checklist(json.readTree(row.getString("lines")),
						row.getObject("created_at", OffsetDateTime.class)))
				.optional()
				.orElse(null);
			if (checklist != null) {
				for (JsonNode line : checklist.lines()) {
					if (!claimed.contains(line.get("number").asInt())) {
						unclaimed.add(new LineView(line.get("number").asInt(), line.get("text").asString(),
								line.path("section").asString("")));
					}
				}
			}
			boolean documentChanged = jdbc.sql("""
					SELECT EXISTS (SELECT 1 FROM brain.requirement_checklists c
					    JOIN brain.requirement_documents d ON d.organization_id = c.organization_id AND d.id = c.document_id
					    WHERE c.organization_id = :orgId AND c.document_id = :documentId
					      AND c.document_version < d.version_number)
					""")
				.param("orgId", orgId)
				.param("documentId", documentId)
				.query(Boolean.class)
				.single();
			return new InventoryView(items, unclaimed, documentChanged, checklist == null ? 0 : checklist.lines().size(),
					checklist == null ? null : checklist.createdAt(),
					runs.latest(orgId, documentId, "REQUIREMENTS").orElse(null));
		});
	}

	ItemView update(UUID orgId, UUID itemId, ItemUpdate update) {
		UUID actor = currentUser.get().id();
		return orgTx.inOrg(orgId, Permission.VIEW, () -> {
			orgAccess.requireWritable(orgId);
			Target target = jdbc.sql("""
					SELECT i.version, i.project_id, d.approver_job_role_id
					FROM brain.requirement_items i
					JOIN brain.requirement_documents d ON d.organization_id = i.organization_id AND d.id = i.document_id
					WHERE i.organization_id = :orgId AND i.id = :id
					FOR UPDATE OF i
					""")
				.param("orgId", orgId)
				.param("id", itemId)
				.query((row, rowNumber) -> new Target(row.getLong("version"), row.getObject("project_id", UUID.class),
						row.getObject("approver_job_role_id", UUID.class)))
				.optional()
				.orElseThrow(() -> new NotFoundException("Requirement not found."));
			access.requireEditor(orgId, target.projectId(), target.approverRole(), actor);
			access.requireWritable(orgId, target.projectId());
			if (update.version() == null || update.version() != target.version()) {
				throw new ConflictException("This requirement was changed by someone else. Reload and try again.");
			}
			if (!fits(update.title(), 200) || !fits(update.description(), 2000) || !CATEGORIES.contains(update.category())
					|| !PRIORITIES.contains(update.priority())
					|| !("EXTRACTED".equals(update.status()) || "DISMISSED".equals(update.status()))) {
				throw new UnprocessableException("Check the title, description, category, priority and status.");
			}
			jdbc.sql("""
					UPDATE brain.requirement_items
					SET title = :title, description = :description, category = :category, priority = :priority,
					    status = :status, edited = true, source_changed = false, updated_by = :actor, updated_at = now(), version = version + 1
					WHERE organization_id = :orgId AND id = :id
					""")
				.param("title", update.title().strip())
				.param("description", update.description().strip())
				.param("category", update.category())
				.param("priority", update.priority())
				.param("status", update.status())
				.param("actor", actor)
				.param("orgId", orgId)
				.param("id", itemId)
				.update();
			auditLog.record(orgId, "REQUIREMENT_UPDATED", "REQUIREMENT", itemId, Map.of("status", update.status()));
			return jdbc.sql("SELECT " + COLUMNS + " FROM brain.requirement_items WHERE organization_id = :orgId AND id = :id")
				.param("orgId", orgId)
				.param("id", itemId)
				.query(mapper)
				.single();
		});
	}

	// The methods below must run inside an organization transaction.

	String documentText(UUID orgId, UUID documentId) {
		return jdbc.sql("""
				SELECT extracted_text FROM brain.requirement_documents WHERE organization_id = :orgId AND id = :id
				""")
			.param("orgId", orgId)
			.param("id", documentId)
			.query(String.class)
			.single();
	}

	Map<Integer, JsonNode> partResults(UUID orgId, UUID documentId, String fingerprint) {
		Map<Integer, JsonNode> results = new HashMap<>();
		jdbc.sql("""
				SELECT part, output::text AS output FROM brain.requirement_part_results
				WHERE organization_id = :orgId AND document_id = :documentId AND fingerprint = :fingerprint
				""")
			.param("orgId", orgId)
			.param("documentId", documentId)
			.param("fingerprint", fingerprint)
			.query(row -> {
				results.put(row.getInt("part"), json.readTree(row.getString("output")));
			});
		return results;
	}

	void clearParts(UUID orgId, UUID documentId, String fingerprint) {
		jdbc.sql("""
				DELETE FROM brain.requirement_part_results
				WHERE organization_id = :orgId AND document_id = :documentId AND fingerprint = :fingerprint
				""")
			.param("orgId", orgId)
			.param("documentId", documentId)
			.param("fingerprint", fingerprint)
			.update();
	}

	void savePart(UUID orgId, UUID documentId, String fingerprint, int part, JsonNode output) {
		jdbc.sql("""
				INSERT INTO brain.requirement_part_results (organization_id, document_id, fingerprint, part, output)
				VALUES (:orgId, :documentId, :fingerprint, :part, CAST(:output AS jsonb))
				ON CONFLICT DO NOTHING
				""")
			.param("orgId", orgId)
			.param("documentId", documentId)
			.param("fingerprint", fingerprint)
			.param("part", part)
			.param("output", json.writeValueAsString(output))
			.update();
	}

	void validate(JsonNode result) {
		JsonNode items = result == null ? null : result.get("requirements");
		if (items == null || !items.isArray()) {
			throw new InvalidAiOutputException();
		}
		for (JsonNode item : items) {
			if (!fits(item.path("title").asString(""), 200) || !fits(item.path("description").asString(""), 2000)
					|| !fits(item.path("module").asString(""), 80)
					|| !CATEGORIES.contains(item.path("category").asString(""))
					|| !PRIORITIES.contains(item.path("priority").asString("")) || !item.path("lineRefs").isArray()
					|| item.path("question").asString("").length() > 1000) {
				throw new InvalidAiOutputException();
			}
		}
	}

	/**
	 * Replaces untouched requirements and keeps the ones a person edited or dismissed. A requirement found again keeps
	 * its number. Returns how many requirements the document now has.
	 */
	int save(UUID orgId, UUID projectId, UUID documentId, UUID runId, JsonNode chunks, List<JsonNode> results) {
		Map<Integer, JsonNode> lines = new HashMap<>();
		ArrayNode checklist = json.createArrayNode();
		for (JsonNode chunk : chunks) {
			for (JsonNode line : chunk.get("lines")) {
				lines.put(line.get("number").asInt(), line);
				if (line.path("claimable").asBoolean(false)) {
					checklist.add(line);
				}
			}
		}
		Map<String, Found> found = new LinkedHashMap<>();
		for (JsonNode result : results) {
			for (JsonNode item : result.get("requirements")) {
				Found entry = found.computeIfAbsent(key(item.get("title").asString()), unused -> new Found(item, new TreeSet<>()));
				item.get("lineRefs").forEach(ref -> {
					if (lines.containsKey(ref.asInt())) {
						entry.refs().add(ref.asInt());
					}
				});
			}
		}
		if (found.isEmpty()) {
			throw new InvalidAiOutputException();
		}
		Map<String, ItemView> kept = new HashMap<>();
		Map<String, Integer> numbers = new HashMap<>();
		int highest = 0;
		for (ItemView item : items(orgId, documentId)) {
			int number = Integer.parseInt(item.code().substring(4));
			highest = Math.max(highest, number);
			if (item.edited() || "DISMISSED".equals(item.status())) {
				kept.put(key(item.title()), item);
			}
			else {
				numbers.put(key(item.title()), number);
			}
		}
		jdbc.sql("""
				DELETE FROM brain.requirement_items
				WHERE organization_id = :orgId AND document_id = :documentId AND NOT edited AND status <> 'DISMISSED'
				""")
			.param("orgId", orgId)
			.param("documentId", documentId)
			.update();
		// A requirement a person kept still points at the lines of the new text.
		kept.forEach((title, item) -> relink(orgId, item.id(), found.get(title), lines));
		int count = kept.size();
		for (Map.Entry<String, Found> entry : found.entrySet()) {
			if (kept.containsKey(entry.getKey()) || count >= MAX_ITEMS) {
				continue;
			}
			Integer number = numbers.get(entry.getKey());
			insert(orgId, projectId, documentId, runId, number != null ? number : ++highest, entry.getValue(), lines);
			count++;
		}
		jdbc.sql("""
				INSERT INTO brain.requirement_checklists (organization_id, document_id, ai_run_id, lines, document_version)
				SELECT :orgId, :documentId, :runId, CAST(:lines AS jsonb), version_number
				FROM brain.requirement_documents WHERE organization_id = :orgId AND id = :documentId
				ON CONFLICT (organization_id, document_id)
				DO UPDATE SET ai_run_id = :runId, lines = CAST(:lines AS jsonb), created_at = now(),
				    document_version = excluded.document_version
				""")
			.param("orgId", orgId)
			.param("documentId", documentId)
			.param("runId", runId)
			.param("lines", json.writeValueAsString(checklist))
			.update();
		jdbc.sql("DELETE FROM brain.requirement_part_results WHERE organization_id = :orgId AND document_id = :documentId")
			.param("orgId", orgId)
			.param("documentId", documentId)
			.update();
		return count;
	}

	private void relink(UUID orgId, UUID itemId, Found found, Map<Integer, JsonNode> lines) {
		if (found == null) {
			jdbc.sql("""
					UPDATE brain.requirement_items SET line_refs = '[]'::jsonb
					WHERE organization_id = :orgId AND id = :id AND source_changed
					""")
				.param("orgId", orgId)
				.param("id", itemId)
				.update();
			return;
		}
		ArrayNode refs = json.createArrayNode();
		found.refs().forEach(refs::add);
		jdbc.sql("""
				UPDATE brain.requirement_items SET line_refs = CAST(:refs AS jsonb), source_text = :source
				WHERE organization_id = :orgId AND id = :id
				""")
			.param("refs", json.writeValueAsString(refs))
			.param("source", source(found, lines))
			.param("orgId", orgId)
			.param("id", itemId)
			.update();
	}

	private static String source(Found found, Map<Integer, JsonNode> lines) {
		StringBuilder source = new StringBuilder();
		for (int ref : found.refs()) {
			if (source.length() < MAX_SOURCE) {
				source.append(source.isEmpty() ? "" : "\n").append(lines.get(ref).get("text").asString());
			}
		}
		return source.length() > MAX_SOURCE ? source.substring(0, MAX_SOURCE) : source.toString();
	}

	private void insert(UUID orgId, UUID projectId, UUID documentId, UUID runId, int number, Found found,
			Map<Integer, JsonNode> lines) {
		JsonNode item = found.item();
		ArrayNode refs = json.createArrayNode();
		found.refs().forEach(refs::add);
		String section = found.refs().isEmpty() ? "" : lines.get(found.refs().first()).path("section").asString("");
		boolean unclear = item.path("ambiguous").asBoolean(false) || found.refs().isEmpty();
		String question = item.path("question").asString("").strip();
		jdbc.sql("""
				INSERT INTO brain.requirement_items
				    (id, organization_id, project_id, document_id, code_number, title, description, category, module,
				     priority, section, source_text, line_refs, status, question, ai_run_id)
				VALUES (:id, :orgId, :projectId, :documentId, :number, :title, :description, :category, :module,
				        :priority, :section, :source, CAST(:refs AS jsonb), :status, :question, :runId)
				""")
			.param("id", UUID.randomUUID())
			.param("orgId", orgId)
			.param("projectId", projectId)
			.param("documentId", documentId)
			.param("number", number)
			.param("title", item.get("title").asString().strip())
			.param("description", item.get("description").asString().strip())
			.param("category", item.get("category").asString())
			.param("module", item.get("module").asString().strip())
			.param("priority", item.get("priority").asString())
			.param("section", section)
			.param("source", source(found, lines))
			.param("refs", json.writeValueAsString(refs))
			.param("status", unclear ? "NEEDS_CLARIFICATION" : "EXTRACTED")
			.param("question", unclear && !question.isEmpty() ? question : null, Types.VARCHAR)
			.param("runId", runId)
			.update();
	}

	private List<ItemView> items(UUID orgId, UUID documentId) {
		return jdbc.sql("SELECT " + COLUMNS + """
				FROM brain.requirement_items
				WHERE organization_id = :orgId AND document_id = :documentId
				ORDER BY code_number
				""")
			.param("orgId", orgId)
			.param("documentId", documentId)
			.query(mapper)
			.list();
	}

	static String code(int number) {
		return String.format(Locale.ROOT, "REQ-%03d", number);
	}

	private static String key(String title) {
		return title.toLowerCase(Locale.ROOT).replaceAll("[^\\p{L}\\p{N}]+", " ").strip();
	}

	private static boolean fits(String value, int max) {
		return value != null && !value.isBlank() && value.strip().length() <= max;
	}

	private record Found(JsonNode item, TreeSet<Integer> refs) {
	}

	private record Target(long version, UUID projectId, UUID approverRole) {
	}

	private record Checklist(JsonNode lines, OffsetDateTime createdAt) {
	}

	record ItemView(UUID id, UUID documentId, String code, String title, String description, String category,
			String module, String priority, String section, String sourceText, JsonNode lineRefs, String status,
			String question, boolean edited, OffsetDateTime updatedAt, long version, boolean sourceChanged) {

		ItemView settledBy(Set<String> settled) {
			return new ItemView(id, documentId, code, title, description, category, module, priority, section, sourceText, lineRefs, Pipeline.status(status, code, settled), question, edited, updatedAt, version, sourceChanged);
		}

	}

	record LineView(int number, String text, String section) {
	}

	record InventoryView(List<ItemView> items, List<LineView> unclaimed, boolean documentChanged, int checkedLines, OffsetDateTime extractedAt,
			AiRunStore.RunView latestRun) {
	}

	record ItemUpdate(String title, String description, String category, String priority, String status, Long version) {
	}

}
