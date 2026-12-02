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
import java.util.NavigableMap;
import java.util.Objects;
import java.util.Optional;
import java.util.Set;
import java.util.TreeMap;
import java.util.TreeSet;
import java.util.UUID;
import java.util.regex.Pattern;
import java.util.stream.Collectors;

import com.projectbrain.audit.api.AuditLog;
import com.projectbrain.identity.api.CurrentUserProvider;
import com.projectbrain.organization.api.OrgTx;
import com.projectbrain.plans.api.OrganizationAccess;
import com.projectbrain.requirement.InventoryMatcher.Candidate;
import com.projectbrain.requirement.SourceCheck.Line;
import com.projectbrain.requirement.SourceRepairs.Repair;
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
import tools.jackson.databind.node.ObjectNode;

@Service
class RequirementInventoryService {

	private static final Set<String> CATEGORIES = Set.of("FUNCTIONAL", "NON_FUNCTIONAL", "FRONTEND", "BACKEND",
			"DATABASE", "AUTH", "API", "INTEGRATION", "MEDIA", "DEPLOYMENT", "TESTING", "CONSTRAINT");

	private static final Set<String> PRIORITIES = Set.of("LOW", "MEDIUM", "HIGH", "URGENT");

	private static final int MAX_ITEMS = 1000;

	private static final int MAX_SOURCE = 2000;

	private static final int MAX_HISTORY = 20;

	private static final Pattern NOTE = Pattern.compile("(?i)^(depends on|hands off|reports to)\\b");

	private static final String COLUMNS = """
			id, document_id, code_number, title, description, category, module, priority, section, source_text,
			line_refs::text AS line_refs, status, question, edited, updated_at, version, source_changed,
			not_found, history::text AS history, quote_unverified, source_confirmed,
			superseded_by::text AS superseded_by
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
				row.getBoolean("source_changed"), row.getBoolean("not_found"), json.readTree(row.getString("history")),
				row.getBoolean("quote_unverified"), row.getBoolean("source_confirmed"),
				strings(json.readTree(row.getString("superseded_by"))), null);
	}

	InventoryView get(UUID orgId, UUID documentId) {
		return orgTx.inOrg(orgId, Permission.VIEW, () -> {
			analyses.requireDocument(orgId, documentId);
			Set<String> settled = Pipeline.settled(jdbc, orgId, documentId);
			List<ItemView> items = items(orgId, documentId).stream().map(item -> item.settledBy(settled)).toList();
			Set<Integer> claimed = new HashSet<>();
			items.forEach(item -> item.lineRefs().forEach(ref -> claimed.add(ref.asInt())));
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
			List<LineView> unclaimed = new ArrayList<>();
			LineCounts counts = counts(checklist, claimed, unclaimed);
			NavigableMap<Integer, Line> lines = checklist == null ? new TreeMap<>() : SourceCheck.lines(checklist.lines());
			List<ItemView> checked = items.stream()
				.map(item -> item.inState(SourceRepairs.state(item, lines).name()))
				.toList();
			int toValidate = (int) checked.stream()
				.filter(item -> !Set.of("VERIFIED", "DISMISSED", "SUPERSEDED").contains(item.sourceState()))
				.count();
			Coverage coverage = new Coverage(counts.toCheck(), SourceRepairs.verifiedLines(items, lines).size(),
					toValidate);
			List<RepairView> repairs = checklist == null ? List.of()
					: SourceRepairs.propose(items, lines)
						.stream()
						.map(repair -> new RepairView(repair.item().id(), repair.item().code(), repair.kind().name(),
								repair.item().version(), repair.message()))
						.toList();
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
			List<LineView> toReview = unclaimed.stream().map(line -> line.because(reason(line.number(), lines))).toList();
			return new InventoryView(checked, toReview, documentChanged, counts.toCheck(), counts, coverage, repairs,
					checklist == null ? null : checklist.createdAt(),
					runs.latest(orgId, documentId, "REQUIREMENTS").orElse(null));
		});
	}

	/** Why an unclaimed line may be harmless. Anything not recognised is left to be checked. */
	private static String reason(int number, NavigableMap<Integer, Line> lines) {
		Line line = lines.get(number);
		if (SourceCheck.tableHeader(number, lines)) {
			return "TABLE_HEADER";
		}
		if (line.summarises()) {
			return "SUMMARY";
		}
		return NOTE.matcher(line.text()).find() ? "NOTE" : "TO_CHECK";
	}

	/** Where every line of the document went. A line no requirement claims is a heading, an introduction or to review. */
	private static LineCounts counts(Checklist checklist, Set<Integer> claimed, List<LineView> unclaimed) {
		if (checklist == null) {
			return new LineCounts(0, 0, 0, 0, 0, 0, 0, true);
		}
		int total = 0;
		int toCheck = 0;
		int inRequirements = 0;
		int headings = 0;
		int leadIns = 0;
		int dividers = 0;
		boolean everyLine = true;
		for (JsonNode line : checklist.lines()) {
			total++;
			// Checklists saved before every line was kept hold only the lines that had to be claimed.
			String kind = line.path("kind").asString("");
			everyLine &= !kind.isEmpty();
			boolean claimable = line.path("claimable").asBoolean(false);
			if (claimable) {
				toCheck++;
			}
			if (claimed.contains(line.get("number").asInt())) {
				inRequirements++;
			}
			else if (claimable) {
				unclaimed.add(new LineView(line.get("number").asInt(), line.get("text").asString(),
						line.path("section").asString(""), "TO_CHECK"));
			}
			else if ("HEADING".equals(kind)) {
				headings++;
			}
			else if ("LEAD_IN".equals(kind)) {
				leadIns++;
			}
			else {
				dividers++;
			}
		}
		return new LineCounts(total, toCheck, inRequirements, headings, leadIns, dividers, unclaimed.size(), everyLine);
	}

	ItemView update(UUID orgId, UUID itemId, ItemUpdate update) {
		UUID actor = currentUser.get().id();
		return orgTx.inOrg(orgId, Permission.VIEW, () -> {
			lockForEdit(orgId, itemId, update.version(), actor);
			if (!fits(update.title(), 200) || !fits(update.description(), 2000) || !CATEGORIES.contains(update.category())
					|| !PRIORITIES.contains(update.priority())
					|| !("EXTRACTED".equals(update.status()) || "DISMISSED".equals(update.status()))) {
				throw new UnprocessableException("Check the title, description, category, priority and status.");
			}
			jdbc.sql("""
					UPDATE brain.requirement_items
					SET title = :title, description = :description, category = :category, priority = :priority,
					    status = :status, edited = true, source_changed = false,
					    superseded_by = CASE WHEN :status = 'DISMISSED' THEN superseded_by ELSE '[]'::jsonb END, updated_by = :actor, updated_at = now(), version = version + 1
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
			return one(orgId, itemId);
		});
	}

	/** Carries out a repair the inventory proposes. It is worked out again, so only a current proposal applies. */
	ItemView repair(UUID orgId, UUID itemId, RepairRequest request) {
		UUID actor = currentUser.get().id();
		return orgTx.inOrg(orgId, Permission.VIEW, () -> {
			UUID documentId = lockForEdit(orgId, itemId, request.version(), actor);
			NavigableMap<Integer, Line> lines = SourceCheck.lines(checklist(orgId, documentId));
			List<ItemView> items = items(orgId, documentId);
			ItemView item = items.stream().filter(candidate -> candidate.id().equals(itemId)).findFirst().orElseThrow();
			Repair repair = SourceRepairs.propose(items, lines)
				.stream()
				.filter(proposed -> proposed.item().id().equals(itemId) && proposed.kind().name().equals(request.kind()))
				.findFirst()
				.orElse(null);
			// A person may always say that a doubted source is right, or that a proposed repeat is to be kept.
			boolean confirming = "CONFIRM_SOURCE".equals(request.kind())
					&& (SourceRepairs.state(item, lines) == SourceRepairs.State.NEEDS_REVIEW || SourceRepairs
						.propose(items, lines)
						.stream()
						.anyMatch(proposed -> proposed.item().id().equals(itemId)
								&& (proposed.kind() == SourceRepairs.Kind.MARK_DUPLICATE
										|| proposed.kind() == SourceRepairs.Kind.DISMISS_PLACEHOLDER)));
			if (repair == null && !confirming) {
				throw new UnprocessableException("This repair is no longer proposed. Reload and check again.");
			}
			ArrayNode history = history(item, null, actor, request.kind());
			if (confirming) {
				confirmSource(orgId, itemId, history);
			}
			else {
				switch (repair.kind()) {
					case USE_LINE -> useLine(orgId, item, repair.line(), lines, history);
					case RESTORE_WORDING -> restore(orgId, item, repair.wording(), history);
					case SUPERSEDE, MARK_DUPLICATE -> supersede(orgId, documentId, itemId, repair.supersededBy(), history);
					case DISMISS_PLACEHOLDER -> dismiss(orgId, itemId, history);
					case CONFIRM_SOURCE -> confirmSource(orgId, itemId, history);
				}
			}
			jdbc.sql("""
					UPDATE brain.requirement_items SET updated_by = :actor, updated_at = now(), version = version + 1
					WHERE organization_id = :orgId AND id = :id
					""").param("actor", actor).param("orgId", orgId).param("id", itemId).update();
			auditLog.record(orgId, "REQUIREMENT_REPAIRED", "REQUIREMENT", itemId, Map.of("repair", request.kind()));
			ItemView saved = one(orgId, itemId);
			return saved.inState(SourceRepairs.state(saved, lines).name());
		});
	}

	private void confirmSource(UUID orgId, UUID itemId, ArrayNode history) {
		jdbc.sql("""
				UPDATE brain.requirement_items
				SET source_confirmed = true, quote_unverified = false, history = CAST(:history AS jsonb)
				WHERE organization_id = :orgId AND id = :id
				""")
			.param("history", json.writeValueAsString(history))
			.param("orgId", orgId)
			.param("id", itemId)
			.update();
	}

	private void dismiss(UUID orgId, UUID itemId, ArrayNode history) {
		jdbc.sql("""
				UPDATE brain.requirement_items SET status = 'DISMISSED', history = CAST(:history AS jsonb)
				WHERE organization_id = :orgId AND id = :id
				""")
			.param("history", json.writeValueAsString(history))
			.param("orgId", orgId)
			.param("id", itemId)
			.update();
	}

	private void useLine(UUID orgId, ItemView item, int number, NavigableMap<Integer, Line> lines, ArrayNode history) {
		TreeSet<Integer> refs = SourceCheck.withLine(number, SourceRepairs.refs(item), lines);
		String source = refs.stream().map(ref -> lines.get(ref).text()).collect(Collectors.joining("\n"));
		jdbc.sql("""
				UPDATE brain.requirement_items SET line_refs = CAST(:refs AS jsonb), source_text = :source
				WHERE organization_id = :orgId AND id = :id
				""")
			.param("refs", refs(refs))
			.param("source", source.length() > MAX_SOURCE ? source.substring(0, MAX_SOURCE) : source)
			.param("orgId", orgId)
			.param("id", item.id())
			.update();
		confirmSource(orgId, item.id(), history);
	}

	private void restore(UUID orgId, ItemView item, JsonNode wording, ArrayNode history) {
		jdbc.sql("""
				UPDATE brain.requirement_items
				SET title = :title, description = :description, category = :category, module = :module,
				    priority = :priority, edited = true
				WHERE organization_id = :orgId AND id = :id
				""")
			.param("title", wording.path("title").asString(item.title()))
			.param("description", wording.path("description").asString(item.description()))
			.param("category", wording.path("category").asString(item.category()))
			.param("module", wording.path("module").asString(item.module()))
			.param("priority", wording.path("priority").asString(item.priority()))
			.param("orgId", orgId)
			.param("id", item.id())
			.update();
		confirmSource(orgId, item.id(), history);
	}

	/** The replaced requirement is kept, set aside and pointed at its replacements, which count as found. */
	private void supersede(UUID orgId, UUID documentId, UUID itemId, List<String> by, ArrayNode history) {
		jdbc.sql("""
				UPDATE brain.requirement_items
				SET status = 'DISMISSED', superseded_by = CAST(:by AS jsonb), history = CAST(:history AS jsonb)
				WHERE organization_id = :orgId AND id = :id
				""")
			.param("by", json.writeValueAsString(by))
			.param("history", json.writeValueAsString(history))
			.param("orgId", orgId)
			.param("id", itemId)
			.update();
		for (String code : by) {
			jdbc.sql("""
					UPDATE brain.requirement_items SET not_found = false, version = version + 1
					WHERE organization_id = :orgId AND document_id = :documentId AND code_number = :number AND not_found
					""")
				.param("orgId", orgId)
				.param("documentId", documentId)
				.param("number", Integer.parseInt(code.substring(4)))
				.update();
		}
	}

	/** Locks a requirement the person may change and returns its document. */
	private UUID lockForEdit(UUID orgId, UUID itemId, Long version, UUID actor) {
		orgAccess.requireWritable(orgId);
		Target target = jdbc.sql("""
				SELECT i.version, i.project_id, i.document_id, d.approver_job_role_id
				FROM brain.requirement_items i
				JOIN brain.requirement_documents d ON d.organization_id = i.organization_id AND d.id = i.document_id
				WHERE i.organization_id = :orgId AND i.id = :id
				FOR UPDATE OF i
				""")
			.param("orgId", orgId)
			.param("id", itemId)
			.query((row, rowNumber) -> new Target(row.getLong("version"), row.getObject("project_id", UUID.class),
					row.getObject("document_id", UUID.class), row.getObject("approver_job_role_id", UUID.class)))
			.optional()
			.orElseThrow(() -> new NotFoundException("Requirement not found."));
		access.requireEditor(orgId, target.projectId(), target.approverRole(), actor);
		access.requireWritable(orgId, target.projectId());
		if (version == null || version != target.version()) {
			throw new ConflictException("This requirement was changed by someone else. Reload and try again.");
		}
		return target.documentId();
	}

	private ItemView one(UUID orgId, UUID itemId) {
		return jdbc.sql("SELECT " + COLUMNS + " FROM brain.requirement_items WHERE organization_id = :orgId AND id = :id")
			.param("orgId", orgId)
			.param("id", itemId)
			.query(mapper)
			.single();
	}

	private List<JsonNode> checklist(UUID orgId, UUID documentId) {
		List<JsonNode> lines = new ArrayList<>();
		jdbc.sql("""
				SELECT lines::text FROM brain.requirement_checklists
				WHERE organization_id = :orgId AND document_id = :documentId
				""")
			.param("orgId", orgId)
			.param("documentId", documentId)
			.query(String.class)
			.optional()
			.ifPresent(text -> json.readTree(text).forEach(lines::add));
		return lines;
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

	/** The uploaded file, when it was kept, so its text can be read again with today's reader. */
	Optional<RequirementService.OriginalFile> documentFile(UUID orgId, UUID documentId) {
		return jdbc.sql("""
				SELECT d.name, d.media_type, f.content
				FROM brain.requirement_documents d
				JOIN brain.requirement_document_files f
				    ON f.organization_id = d.organization_id AND f.document_id = d.id
				WHERE d.organization_id = :orgId AND d.id = :id
				""")
			.param("orgId", orgId)
			.param("id", documentId)
			.query((row, rowNumber) -> new RequirementService.OriginalFile(row.getString("name"),
					row.getString("media_type"), row.getBytes("content")))
			.optional();
	}

	/** Stores a better reading of the same file. A text that changed meanwhile is left alone. */
	void replaceText(UUID orgId, UUID documentId, String previous, String text) {
		jdbc.sql("""
				UPDATE brain.requirement_documents SET extracted_text = :text
				WHERE organization_id = :orgId AND id = :id AND extracted_text = :previous
				""")
			.param("text", text)
			.param("previous", previous)
			.param("orgId", orgId)
			.param("id", documentId)
			.update();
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
	 * Updates the inventory with a new extraction without deleting anything. A requirement found again keeps its number
	 * and its earlier wording is remembered; one that a person edited or dismissed keeps their wording; one that is not
	 * found again is marked. Returns how many requirements the document now has.
	 */
	int save(UUID orgId, UUID projectId, UUID documentId, UUID runId, JsonNode chunks, List<JsonNode> results) {
		Map<Integer, JsonNode> lines = new LinkedHashMap<>();
		ArrayNode checklist = json.createArrayNode();
		for (JsonNode chunk : chunks) {
			for (JsonNode line : chunk.get("lines")) {
				lines.put(line.get("number").asInt(), line);
				checklist.add(line);
			}
		}
		NavigableMap<Integer, Line> document = SourceCheck.lines(checklist);
		Map<String, Found> merged = new LinkedHashMap<>();
		for (JsonNode result : results) {
			for (JsonNode item : result.get("requirements")) {
				Found next = cited(item, document);
				merged.merge(InventoryMatcher.key(item.get("title").asString()), next, (first, second) -> {
					first.refs().addAll(second.refs());
					return new Found(first.item(), first.refs(), first.unverified() && second.unverified());
				});
			}
		}
		if (merged.isEmpty()) {
			throw new InvalidAiOutputException();
		}
		List<Found> found = new ArrayList<>(merged.values());
		List<ItemView> stored = items(orgId, documentId);
		boolean sameDocument = sameDocument(orgId, documentId);
		Map<Integer, Integer> matches = InventoryMatcher.match(
				stored.stream()
					.map(item -> new Candidate(item.title(), sameDocument
							? statements(SourceRepairs.refs(item), document) : statements(item.sourceText(), document)))
					.toList(),
				found.stream()
					.map(entry -> new Candidate(entry.item().get("title").asString(), sameDocument
							? statements(entry.refs(), document) : statements(source(entry, lines), document)))
					.toList());
		int highest = stored.stream().mapToInt(item -> Integer.parseInt(item.code().substring(4))).max().orElse(0);
		int count = stored.size();
		for (int next = 0; next < found.size(); next++) {
			Integer old = matches.get(next);
			if (old != null) {
				update(orgId, runId, stored.get(old), found.get(next), lines);
			}
			else if (count < MAX_ITEMS) {
				insert(orgId, projectId, documentId, runId, ++highest, found.get(next), lines);
				count++;
			}
		}
		Set<Integer> matched = new HashSet<>(matches.values());
		for (int old = 0; old < stored.size(); old++) {
			if (!matched.contains(old)) {
				markNotFound(orgId, stored.get(old), lines);
			}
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

	/** What one extracted requirement cites, trusting its quoted words over its line numbers. */
	private static Found cited(JsonNode item, NavigableMap<Integer, Line> document) {
		TreeSet<Integer> refs = new TreeSet<>();
		item.get("lineRefs").forEach(ref -> {
			if (document.containsKey(ref.asInt())) {
				refs.add(ref.asInt());
			}
		});
		if (!item.has("quote")) {
			return new Found(item, refs, false);
		}
		Optional<TreeSet<Integer>> quoted = SourceCheck.citedBy(item.get("quote").asString(""), refs, document);
		return new Found(item, quoted.orElse(refs), quoted.isEmpty());
	}

	/** Whether the stored checklist was made from the document as it is now, so line numbers still mean the same. */
	private boolean sameDocument(UUID orgId, UUID documentId) {
		return jdbc.sql("""
				SELECT EXISTS (SELECT 1 FROM brain.requirement_checklists c
				    JOIN brain.requirement_documents d ON d.organization_id = c.organization_id AND d.id = c.document_id
				    WHERE c.organization_id = :orgId AND c.document_id = :documentId
				      AND c.document_version = d.version_number)
				""")
			.param("orgId", orgId)
			.param("documentId", documentId)
			.query(Boolean.class)
			.single();
	}

	private static Set<String> statements(Iterable<Integer> refs, NavigableMap<Integer, Line> document) {
		Set<String> all = new HashSet<>();
		Set<String> own = new HashSet<>();
		refs.forEach(ref -> {
			Line line = document.get(ref);
			if (line != null) {
				String key = ref + ":" + line.text().strip();
				all.add(key);
				if (!line.introduces()) {
					own.add(key);
				}
			}
		});
		return own.isEmpty() ? all : own;
	}

	/** For a changed document, where only the words can be compared. */
	private static Set<String> statements(String source, NavigableMap<Integer, Line> document) {
		Set<String> introductions = document.values()
			.stream()
			.filter(Line::introduces)
			.map(line -> line.text().strip())
			.collect(Collectors.toSet());
		Set<String> all = sourceLines(source);
		Set<String> own = all.stream().filter(line -> !introductions.contains(line)).collect(Collectors.toSet());
		return own.isEmpty() ? all : own;
	}

	private void update(UUID orgId, UUID runId, ItemView old, Found found, Map<Integer, JsonNode> lines) {
		// What a person wrote or dismissed stays; only its link to the document moves.
		String source = source(found, lines);
		boolean moved = !found.refs().isEmpty() && !sourceLines(source).equals(sourceLines(old.sourceText()));
		if (old.edited() || "DISMISSED".equals(old.status())) {
			relink(orgId, old.id(), found.refs(), source, moved ? history(old, runId, null, null) : existing(old));
			return;
		}
		JsonNode item = found.item();
		boolean unclear = unclear(found);
		String question = question(found);
		String title = item.get("title").asString().strip();
		String description = item.get("description").asString().strip();
		String category = item.get("category").asString();
		String module = item.get("module").asString().strip();
		String priority = item.get("priority").asString();
		String status = unclear ? "NEEDS_CLARIFICATION" : "EXTRACTED";
		boolean changed = moved || !title.equals(old.title()) || !description.equals(old.description())
				|| !category.equals(old.category()) || !module.equals(old.module()) || !priority.equals(old.priority())
				|| !status.equals(old.status()) || !Objects.equals(question, old.question());
		ArrayNode history = changed ? history(old, runId, null, null) : existing(old);
		String section = found.refs().isEmpty() ? old.section() : section(found, lines);
		jdbc.sql("""
				UPDATE brain.requirement_items
				SET title = :title, description = :description, category = :category, module = :module,
				    priority = :priority, status = :status, question = :question, section = :section,
				    source_text = :source, line_refs = CAST(:refs AS jsonb), history = CAST(:history AS jsonb),
				    ai_run_id = :runId, not_found = false, source_changed = false, version = version + :bump,
				    quote_unverified = :unverified, source_confirmed = source_confirmed AND NOT :moved,
				    updated_at = CASE WHEN :bump = 1 THEN now() ELSE updated_at END
				WHERE organization_id = :orgId AND id = :id
				""")
			.param("title", title)
			.param("description", description)
			.param("category", category)
			.param("module", module)
			.param("priority", priority)
			.param("status", status)
			.param("question", question, Types.VARCHAR)
			.param("section", section)
			.param("source", found.refs().isEmpty() ? old.sourceText() : source)
			.param("refs", refs(found.refs()))
			.param("history", json.writeValueAsString(history))
			.param("runId", runId)
			.param("bump", changed ? 1 : 0)
			.param("unverified", found.unverified())
			.param("moved", moved)
			.param("orgId", orgId)
			.param("id", old.id())
			.update();
	}

	private ArrayNode existing(ItemView item) {
		ArrayNode history = json.createArrayNode();
		item.history().forEach(history::add);
		return history;
	}

	/** The earlier wording and source lines, with a change by an extraction run or by a person's repair added. */
	private ArrayNode history(ItemView old, UUID runId, UUID actor, String repair) {
		ArrayNode history = existing(old);
		ObjectNode entry = history.addObject().put("at", OffsetDateTime.now().toString());
		if (runId != null) {
			entry.put("runId", runId.toString());
		}
		if (repair != null) {
			entry.put("by", actor.toString()).put("repair", repair);
		}
		entry.set("before", json.createObjectNode()
			.put("title", old.title())
			.put("description", old.description())
			.put("category", old.category())
			.put("module", old.module())
			.put("priority", old.priority())
			.put("status", old.status())
			.put("sourceText", old.sourceText()));
		while (history.size() > MAX_HISTORY) {
			history.remove(0);
		}
		return history;
	}

	/** Keeps the requirement and its source text, and points it at wherever those lines are now. */
	private void markNotFound(UUID orgId, ItemView old, Map<Integer, JsonNode> lines) {
		Set<String> wanted = sourceLines(old.sourceText());
		TreeSet<Integer> refs = new TreeSet<>();
		old.lineRefs().forEach(ref -> {
			JsonNode line = lines.get(ref.asInt());
			if (line != null && wanted.remove(line.get("text").asString().strip())) {
				refs.add(ref.asInt());
			}
		});
		lines.forEach((number, line) -> {
			if (wanted.remove(line.get("text").asString().strip())) {
				refs.add(number);
			}
		});
		jdbc.sql("""
				UPDATE brain.requirement_items
				SET not_found = true, line_refs = CAST(:refs AS jsonb),
				    version = version + CASE WHEN not_found THEN 0 ELSE 1 END
				WHERE organization_id = :orgId AND id = :id
				""")
			.param("refs", refs(refs))
			.param("orgId", orgId)
			.param("id", old.id())
			.update();
	}

	private void relink(UUID orgId, UUID itemId, TreeSet<Integer> refs, String source, ArrayNode history) {
		jdbc.sql("""
				UPDATE brain.requirement_items
				SET line_refs = CAST(:refs AS jsonb), source_text = CASE WHEN :source = '' THEN source_text ELSE :source END,
				    history = CAST(:history AS jsonb), not_found = false
				WHERE organization_id = :orgId AND id = :id
				""")
			.param("refs", refs(refs))
			.param("source", source)
			.param("history", json.writeValueAsString(history))
			.param("orgId", orgId)
			.param("id", itemId)
			.update();
	}

	private String refs(TreeSet<Integer> numbers) {
		ArrayNode refs = json.createArrayNode();
		numbers.forEach(refs::add);
		return json.writeValueAsString(refs);
	}

	private static Set<String> sourceLines(String source) {
		return source.lines().map(String::strip).filter(line -> !line.isEmpty()).collect(Collectors.toCollection(HashSet::new));
	}

	private static String section(Found found, Map<Integer, JsonNode> lines) {
		return lines.get(found.refs().first()).path("section").asString("");
	}

	private static boolean unclear(Found found) {
		return found.item().path("ambiguous").asBoolean(false) || found.refs().isEmpty();
	}

	private static String question(Found found) {
		String question = found.item().path("question").asString("").strip();
		return unclear(found) && !question.isEmpty() ? question : null;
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
		String section = found.refs().isEmpty() ? "" : section(found, lines);
		jdbc.sql("""
				INSERT INTO brain.requirement_items
				    (id, organization_id, project_id, document_id, code_number, title, description, category, module,
				     priority, section, source_text, line_refs, status, question, ai_run_id, quote_unverified)
				VALUES (:id, :orgId, :projectId, :documentId, :number, :title, :description, :category, :module,
				        :priority, :section, :source, CAST(:refs AS jsonb), :status, :question, :runId, :unverified)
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
			.param("refs", refs(found.refs()))
			.param("status", unclear(found) ? "NEEDS_CLARIFICATION" : "EXTRACTED")
			.param("question", question(found), Types.VARCHAR)
			.param("runId", runId)
			.param("unverified", found.unverified())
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

	private static List<String> strings(JsonNode array) {
		List<String> result = new ArrayList<>();
		array.forEach(value -> result.add(value.asString()));
		return result;
	}

	static String code(int number) {
		return String.format(Locale.ROOT, "REQ-%03d", number);
	}

	private static boolean fits(String value, int max) {
		return value != null && !value.isBlank() && value.strip().length() <= max;
	}

	private record Found(JsonNode item, TreeSet<Integer> refs, boolean unverified) {
	}

	private record Target(long version, UUID projectId, UUID documentId, UUID approverRole) {
	}

	private record Checklist(JsonNode lines, OffsetDateTime createdAt) {
	}

	record ItemView(UUID id, UUID documentId, String code, String title, String description, String category,
			String module, String priority, String section, String sourceText, JsonNode lineRefs, String status,
			String question, boolean edited, OffsetDateTime updatedAt, long version, boolean sourceChanged, boolean notFound,
			JsonNode history, boolean quoteUnverified, boolean sourceConfirmed, List<String> supersededBy,
			String sourceState) {

		ItemView inState(String state) {
			return new ItemView(id, documentId, code, title, description, category, module, priority, section,
					sourceText, lineRefs, status, question, edited, updatedAt, version, sourceChanged, notFound, history,
					quoteUnverified, sourceConfirmed, supersededBy, state);
		}

		ItemView settledBy(Set<String> settled) {
			return new ItemView(id, documentId, code, title, description, category, module, priority, section, sourceText, lineRefs, Pipeline.status(status, code, settled), question, edited, updatedAt, version, sourceChanged, notFound,
					history, quoteUnverified, sourceConfirmed, supersededBy, sourceState);
		}

	}

	record LineView(int number, String text, String section, String reason) {

		LineView because(String why) {
			return new LineView(number, text, section, why);
		}

	}

	record InventoryView(List<ItemView> items, List<LineView> unclaimed, boolean documentChanged, int checkedLines,
			LineCounts lineCounts, Coverage coverage, List<RepairView> repairs, OffsetDateTime extractedAt,
			AiRunStore.RunView latestRun) {
	}

	/** Every line is in exactly one of: in requirements, heading, lead-in, divider, to review. */
	record LineCounts(int total, int toCheck, int inRequirements, int headings, int leadIns, int dividers, int toReview,
			boolean everyLine) {
	}

	/** Statements are the lines that should be claimed; verified ones are claimed by a requirement that can be trusted. */
	record Coverage(int statements, int verified, int toValidate) {
	}

	record RepairView(UUID itemId, String code, String kind, long version, String message) {
	}

	record RepairRequest(String kind, Long version) {
	}

	record ItemUpdate(String title, String description, String category, String priority, String status, Long version) {
	}

}
