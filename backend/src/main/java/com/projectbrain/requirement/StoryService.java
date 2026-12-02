package com.projectbrain.requirement;

import java.sql.Types;
import java.time.OffsetDateTime;
import java.util.ArrayList;
import java.util.HashMap;
import java.util.HashSet;
import java.util.LinkedHashMap;
import java.util.LinkedHashSet;
import java.util.List;
import java.util.Locale;
import java.util.Map;
import java.util.Set;
import java.util.UUID;

import com.projectbrain.requirement.AiServiceClient.ClarificationAnswer;
import com.projectbrain.audit.api.AuditLog;
import com.projectbrain.requirement.api.KnowledgeChanged;
import com.projectbrain.requirement.api.KnowledgeSourceType;
import com.projectbrain.identity.api.CurrentUserProvider;
import com.projectbrain.organization.api.ApprovalSettings;
import com.projectbrain.organization.api.OrgTx;
import com.projectbrain.organization.api.Permission;
import com.projectbrain.project.api.ProjectLookup;
import com.projectbrain.project.api.ProjectStatus;
import com.projectbrain.requirement.AnalysisService.AnalysisInput;
import com.projectbrain.requirement.AnalysisService.StoryBasis;
import com.projectbrain.shared.web.ConflictException;
import com.projectbrain.shared.web.NotFoundException;
import com.projectbrain.shared.web.PageParams;
import com.projectbrain.shared.web.PageResponse;
import com.projectbrain.shared.web.UnprocessableException;
import com.projectbrain.team.api.JobRoleLookup;
import com.projectbrain.team.api.ProjectTeamLookup;
import com.projectbrain.plans.api.OrganizationAccess;
import org.springframework.context.ApplicationEventPublisher;
import org.springframework.jdbc.core.RowMapper;
import org.springframework.jdbc.core.simple.JdbcClient;
import org.springframework.stereotype.Service;
import tools.jackson.databind.JsonNode;
import tools.jackson.databind.json.JsonMapper;
import tools.jackson.databind.node.ArrayNode;
import tools.jackson.databind.node.ObjectNode;

@Service
class StoryService {

	private static final Set<String> PRIORITIES = Set.of("LOW", "MEDIUM", "HIGH", "URGENT");

	private static final int MAX_CRITERIA = 20;

	private static final int MAX_CRITERION_CHARS = 1000;

	private static final int MAX_ROLES = 100;

	private static final int MAX_COMMENTS = 100;

	private static final int MAX_KEPT_TITLES = 200;

	private static final String COLUMNS = """
			id, document_id, analysis_id, title, as_a, i_want, so_that, acceptance_criteria::text AS acceptance_criteria,
			priority, job_role_id, source_quotes::text AS source_quotes, status, task_id, generated_by, created_at,
			updated_at, version, epic, feature, requirement_codes::text AS requirement_codes, origin,
			review_findings::text AS review_findings,
			(SELECT COALESCE(jsonb_agg(w.depends_on_story_id), '[]'::jsonb) FROM brain.story_dependencies w
			 WHERE w.organization_id = story_drafts.organization_id AND w.story_id = story_drafts.id)::text AS depends_on
			""";

	private final OrgTx orgTx;

	private final JdbcClient jdbc;

	private final AnalysisService analyses;

	private final RequirementAccess access;

	private final JobRoleLookup jobRoles;

	private final CurrentUserProvider currentUser;

	private final AuditLog auditLog;

	private final JsonMapper json;

	private final ProjectTeamLookup team;

	private final ApprovalSettings approvalSettings;

	private final ProjectLookup projects;

	private final ApplicationEventPublisher events;

	private final OrganizationAccess orgAccess;

	private final RowMapper<StoryView> mapper;

	StoryService(OrgTx orgTx, JdbcClient jdbc, AnalysisService analyses, RequirementAccess access, JobRoleLookup jobRoles,
			CurrentUserProvider currentUser, AuditLog auditLog, JsonMapper json, ProjectTeamLookup team,
			ApprovalSettings approvalSettings, ProjectLookup projects, ApplicationEventPublisher events, OrganizationAccess orgAccess) {
		this.orgAccess = orgAccess;
		this.orgTx = orgTx;
		this.jdbc = jdbc;
		this.analyses = analyses;
		this.access = access;
		this.jobRoles = jobRoles;
		this.currentUser = currentUser;
		this.auditLog = auditLog;
		this.json = json;
		this.team = team;
		this.approvalSettings = approvalSettings;
		this.projects = projects;
		this.events = events;
		this.mapper = (row, rowNumber) -> new StoryView(row.getObject("id", UUID.class),
				row.getObject("document_id", UUID.class), row.getObject("analysis_id", UUID.class),
				row.getString("title"), row.getString("as_a"), row.getString("i_want"), row.getString("so_that"),
				json.readTree(row.getString("acceptance_criteria")), row.getString("priority"),
				row.getObject("job_role_id", UUID.class), json.readTree(row.getString("source_quotes")),
				row.getString("status"), row.getObject("task_id", UUID.class),
				row.getObject("generated_by", UUID.class), row.getObject("created_at", OffsetDateTime.class),
				row.getObject("updated_at", OffsetDateTime.class), row.getLong("version"), false, row.getString("epic"),
				row.getString("feature"), json.readTree(row.getString("requirement_codes")), row.getString("origin"),
				json.readTree(row.getString("review_findings")), json.readTree(row.getString("depends_on")));
	}

	PageResponse<StoryView> list(UUID orgId, UUID documentId, PageParams paging) {
		return orgTx.inOrg(orgId, Permission.VIEW, () -> {
			analyses.requireDocument(orgId, documentId);
			long total = jdbc.sql("""
					SELECT count(*) FROM brain.story_drafts
					WHERE organization_id = :orgId AND document_id = :documentId
					""")
				.param("orgId", orgId)
				.param("documentId", documentId)
				.query(Long.class)
				.single();
			List<StoryView> items = jdbc.sql("SELECT " + COLUMNS + """
					FROM brain.story_drafts
					WHERE organization_id = :orgId AND document_id = :documentId
					ORDER BY created_at, id
					LIMIT :limit OFFSET :offset
					""")
				.param("orgId", orgId)
				.param("documentId", documentId)
				.param("limit", paging.size())
				.param("offset", paging.offset())
				.query(mapper)
				.list();
			return new PageResponse<>(withReviewAccess(orgId, items), paging.page(), paging.size(), total);
		});
	}

	StoryView update(UUID orgId, UUID storyId, StoryUpdate update) {
		UUID actor = currentUser.get().id();
		return orgTx.inOrg(orgId, Permission.VIEW, () -> {
			orgAccess.requireWritable(orgId);
			Target target = lockTarget(orgId, storyId);
			access.requireEditor(orgId, target.projectId(), target.approverRole(), actor);
			access.requireWritable(orgId, target.projectId());
			if ("CONVERTED".equals(target.status())) {
				throw new ConflictException("This story is already a task and can't be edited.");
			}
			if (update.version() == null || update.version() != target.version()) {
				throw new ConflictException("This story was changed by someone else. Reload and try again.");
			}
			validate(update);
			if (update.jobRoleId() != null) {
				jobRoles.requireActive(orgId, update.jobRoleId());
			}
			long nextVersion = target.version() + 1;
			jdbc.sql("""
					UPDATE brain.story_drafts
					SET title = :title, as_a = :asA, i_want = :iWant, so_that = :soThat,
					    acceptance_criteria = CAST(:criteria AS jsonb), priority = :priority, job_role_id = :jobRoleId,
					    status = 'DRAFT', review_findings = '[]'::jsonb, updated_at = now(), version = :nextVersion
					WHERE organization_id = :orgId AND id = :id
					""")
				.param("title", update.title().strip())
				.param("asA", update.asA().strip())
				.param("iWant", update.iWant().strip())
				.param("soThat", update.soThat().strip())
				.param("criteria", json.writeValueAsString(update.acceptanceCriteria().stream().map(String::strip).toList()))
				.param("priority", update.priority())
				.param("jobRoleId", update.jobRoleId(), Types.OTHER)
				.param("nextVersion", nextVersion)
				.param("orgId", orgId)
				.param("id", storyId)
				.update();
			boolean reopened = !"DRAFT".equals(target.status());
			if (reopened) {
				jdbc.sql("""
						INSERT INTO brain.story_reviews
						    (id, organization_id, project_id, document_id, story_id, story_version, action, actor_id)
						VALUES (:id, :orgId, :projectId, :documentId, :storyId, :version, 'REOPENED', :actor)
						""")
					.param("id", UUID.randomUUID())
					.param("orgId", orgId)
					.param("projectId", target.projectId())
					.param("documentId", target.documentId())
					.param("storyId", storyId)
					.param("version", nextVersion)
					.param("actor", actor)
					.update();
				// A reopened story is a draft again, so it must leave the knowledge index.
				events.publishEvent(
						new KnowledgeChanged(orgId, target.projectId(), KnowledgeSourceType.STORY, storyId, actor));
			}
			auditLog.record(orgId, "STORY_EDITED", "STORY", storyId, Map.of("version", nextVersion, "reopened", reopened));
			return load(orgId, storyId);
		});
	}

	/** Must run inside an organization transaction. */
	StoryInput loadInput(UUID orgId, UUID documentId) {
		AnalysisInput input = analyses.loadInput(orgId, documentId);
		StoryBasis basis = analyses.storyBasis(orgId, documentId);
		List<String> roles = jobRoles.activeNames(orgId).stream().limit(MAX_ROLES).toList();
		List<String> comments = jdbc.sql("""
				SELECT r.comment
				FROM brain.story_reviews r
				JOIN brain.story_drafts s ON s.organization_id = r.organization_id AND s.id = r.story_id
				WHERE r.organization_id = :orgId AND r.document_id = :documentId
				  AND r.action = 'REJECTED' AND s.status = 'REJECTED'
				ORDER BY r.created_at DESC, r.id
				LIMIT :limit
				""")
			.param("orgId", orgId)
			.param("documentId", documentId)
			.param("limit", MAX_COMMENTS)
			.query(String.class)
			.list();
		List<String> kept = keptTitles(orgId, documentId).stream().limit(MAX_KEPT_TITLES).toList();
		return new StoryInput(basis.analysisId(), basis.analysis().path("summary").asString(""), input.answers(), roles,
				comments, kept);
	}

	/** Must run inside an organization transaction, so a bad result leaves the current stories untouched. */
	void save(UUID orgId, UUID projectId, UUID documentId, UUID runId, UUID analysisId, UUID actor,
			JsonNode generated) {
		List<JsonNode> stories = validateGenerated(generated);
		String documentText = jdbc.sql("""
				SELECT extracted_text FROM brain.requirement_documents WHERE organization_id = :orgId AND id = :id
				""")
			.param("orgId", orgId)
			.param("id", documentId)
			.query(String.class)
			.single();
		// Anything a person wrote or edited stays. A story picked for regeneration is replaced.
		List<UUID> selection = selection(orgId, runId);
		List<Removed> removed = jdbc.sql("""
				SELECT id, title, i_want, acceptance_criteria::text AS criteria FROM brain.story_drafts
				WHERE organization_id = :orgId AND document_id = :documentId
				  AND CASE WHEN :all THEN status = 'DRAFT' AND version = 0 AND origin = 'AI'
				           ELSE status IN ('DRAFT', 'REJECTED')
				                AND id IN (SELECT value::uuid FROM brain.ai_runs r,
				                    jsonb_array_elements_text(r.story_selection) AS value
				                    WHERE r.organization_id = :orgId AND r.id = :runId) END
				ORDER BY created_at, id
				FOR UPDATE
				""")
			.param("orgId", orgId)
			.param("documentId", documentId)
			.param("runId", runId)
			.param("all", selection.isEmpty())
			.query((row, rowNumber) -> new Removed(row.getObject("id", UUID.class), row.getString("title"),
					row.getString("i_want"), json.readTree(row.getString("criteria"))))
			.list();
		for (Removed story : removed) {
			jdbc.sql("DELETE FROM brain.story_drafts WHERE organization_id = :orgId AND id = :id")
				.param("orgId", orgId)
				.param("id", story.id())
				.update();
		}
		Map<String, UUID> byTitle = new HashMap<>();
		jdbc.sql("""
				SELECT id, title FROM brain.story_drafts
				WHERE organization_id = :orgId AND document_id = :documentId AND status <> 'REJECTED'
				""")
			.param("orgId", orgId)
			.param("documentId", documentId)
			.query((row, rowNumber) -> Map.entry(titleKey(row.getString("title")), row.getObject("id", UUID.class)))
			.list()
			.forEach(entry -> byTitle.put(entry.getKey(), entry.getValue()));
		int kept = byTitle.size();
		List<String> added = new ArrayList<>();
		Map<UUID, JsonNode> waiting = new LinkedHashMap<>();
		for (JsonNode story : stories) {
			String key = titleKey(story.get("title").asString());
			if (!byTitle.containsKey(key)) {
				UUID id = insert(orgId, projectId, documentId, analysisId, actor, story, documentText, "AI");
				byTitle.put(key, id);
				added.add(story.get("title").asString().strip());
				waiting.put(id, story.path("dependsOn"));
			}
		}
		if (added.isEmpty()) {
			// Rolls back the delete above, so a useless result can never wipe the existing drafts.
			throw new InvalidAiOutputException();
		}
		Map<UUID, Set<UUID>> edges = dependencies(orgId, documentId);
		waiting.forEach((id, titles) -> {
			for (JsonNode title : titles) {
				UUID prerequisite = byTitle.get(titleKey(title.asString("")));
				// A circle the model suggests is dropped: neither story could ever start.
				if (prerequisite != null && !Dependencies.createsCycle(edges, id, prerequisite)
						&& edges.computeIfAbsent(id, unused -> new HashSet<>()).add(prerequisite)) {
					addDependency(orgId, id, prerequisite);
				}
			}
		});
		ObjectNode summary = json.createObjectNode();
		summary.put("kept", kept);
		summary.set("added", json.valueToTree(added));
		summary.set("removed", json.valueToTree(removed));
		jdbc.sql("UPDATE brain.ai_runs SET change_summary = CAST(:summary AS jsonb) WHERE organization_id = :orgId AND id = :id")
			.param("summary", json.writeValueAsString(summary))
			.param("orgId", orgId)
			.param("id", runId)
			.update();
	}

	/** Must run inside an organization transaction. The stories a run was asked to replace; empty for all drafts. */
	List<UUID> selection(UUID orgId, UUID runId) {
		return jdbc.sql("""
				SELECT value FROM brain.ai_runs r, jsonb_array_elements_text(r.story_selection) AS value
				WHERE r.organization_id = :orgId AND r.id = :runId
				""")
			.param("orgId", orgId)
			.param("runId", runId)
			.query((row, rowNumber) -> UUID.fromString(row.getString("value")))
			.list();
	}

	/** Must run inside an organization transaction. Checks the picked stories can be replaced and records them. */
	void select(UUID orgId, UUID documentId, UUID runId, List<UUID> storyIds) {
		for (UUID storyId : storyIds) {
			boolean replaceable = jdbc.sql("""
					SELECT EXISTS (SELECT 1 FROM brain.story_drafts
					    WHERE organization_id = :orgId AND document_id = :documentId AND id = :id
					      AND status IN ('DRAFT', 'REJECTED') AND jsonb_array_length(requirement_codes) > 0)
					""")
				.param("orgId", orgId)
				.param("documentId", documentId)
				.param("id", storyId)
				.query(Boolean.class)
				.single();
			if (!replaceable) {
				throw new UnprocessableException(
						"Only draft or rejected stories linked to requirements can be regenerated one by one.");
			}
		}
		jdbc.sql("UPDATE brain.ai_runs SET story_selection = CAST(:ids AS jsonb) WHERE organization_id = :orgId AND id = :id")
			.param("ids", json.writeValueAsString(storyIds))
			.param("orgId", orgId)
			.param("id", runId)
			.update();
	}

	/** Must run inside an organization transaction. The requirement codes of the given stories. */
	Set<String> codesOf(UUID orgId, List<UUID> storyIds) {
		Set<String> codes = new LinkedHashSet<>();
		for (UUID storyId : storyIds) {
			codes.addAll(jdbc.sql("""
					SELECT code FROM brain.story_drafts s, jsonb_array_elements_text(s.requirement_codes) AS code
					WHERE s.organization_id = :orgId AND s.id = :id
					""")
				.param("orgId", orgId)
				.param("id", storyId)
				.query(String.class)
				.list());
		}
		return codes;
	}

	StoryView create(UUID orgId, UUID documentId, ManualStory story) {
		UUID actor = currentUser.get().id();
		return orgTx.inOrg(orgId, Permission.VIEW, () -> {
			orgAccess.requireWritable(orgId);
			analyses.requireDocument(orgId, documentId);
			record Owner(UUID projectId, UUID approverRole) {
			}
			Owner owner = jdbc.sql("""
					SELECT project_id, approver_job_role_id FROM brain.requirement_documents
					WHERE organization_id = :orgId AND id = :id
					""")
				.param("orgId", orgId)
				.param("id", documentId)
				.query((row, rowNumber) -> new Owner(row.getObject("project_id", UUID.class),
						row.getObject("approver_job_role_id", UUID.class)))
				.single();
			access.requireEditor(orgId, owner.projectId(), owner.approverRole(), actor);
			access.requireWritable(orgId, owner.projectId());
			validate(new StoryUpdate(story.title(), story.asA(), story.iWant(), story.soThat(),
					story.acceptanceCriteria(), story.priority(), story.jobRoleId(), 0L));
			if (story.jobRoleId() != null) {
				jobRoles.requireActive(orgId, story.jobRoleId());
			}
			StoryBasis basis = analyses.storyBasis(orgId, documentId);
			ObjectNode node = (ObjectNode) json.valueToTree(story);
			node.remove(List.of("jobRoleId", "requirementCodes"));
			node.set("requirementIds",
					json.valueToTree(story.requirementCodes() == null ? List.of() : story.requirementCodes()));
			UUID id = insert(orgId, owner.projectId(), documentId, basis.analysisId(), actor, node, "", "MANUAL");
			jdbc.sql("UPDATE brain.story_drafts SET job_role_id = :role WHERE organization_id = :orgId AND id = :id")
				.param("role", story.jobRoleId(), Types.OTHER)
				.param("orgId", orgId)
				.param("id", id)
				.update();
			auditLog.record(orgId, "STORY_ADDED", "STORY", id, Map.of("documentId", documentId.toString()));
			return load(orgId, id);
		});
	}

	/** Replaces the list of stories this one waits for. */
	StoryView setDependencies(UUID orgId, UUID storyId, List<UUID> prerequisites) {
		UUID actor = currentUser.get().id();
		return orgTx.inOrg(orgId, Permission.VIEW, () -> {
			orgAccess.requireWritable(orgId);
			Target target = lockTarget(orgId, storyId);
			access.requireEditor(orgId, target.projectId(), target.approverRole(), actor);
			access.requireWritable(orgId, target.projectId());
			if ("CONVERTED".equals(target.status())) {
				throw new ConflictException("This story is already a task and can't be changed.");
			}
			Map<UUID, Set<UUID>> edges = dependencies(orgId, target.documentId());
			edges.remove(storyId);
			jdbc.sql("DELETE FROM brain.story_dependencies WHERE organization_id = :orgId AND story_id = :id")
				.param("orgId", orgId)
				.param("id", storyId)
				.update();
			for (UUID prerequisite : new LinkedHashSet<>(prerequisites == null ? List.<UUID>of() : prerequisites)) {
				boolean known = jdbc.sql("""
						SELECT EXISTS (SELECT 1 FROM brain.story_drafts
						    WHERE organization_id = :orgId AND document_id = :documentId AND id = :id)
						""")
					.param("orgId", orgId)
					.param("documentId", target.documentId())
					.param("id", prerequisite)
					.query(Boolean.class)
					.single();
				if (!known || Dependencies.createsCycle(edges, storyId, prerequisite)) {
					throw new UnprocessableException(
							"A story can only wait for other stories of this document, and never in a circle.");
				}
				edges.computeIfAbsent(storyId, unused -> new HashSet<>()).add(prerequisite);
				addDependency(orgId, storyId, prerequisite);
			}
			auditLog.record(orgId, "STORY_DEPENDENCIES_SET", "STORY", storyId, Map.of("count", edges.getOrDefault(storyId, Set.of()).size()));
			return load(orgId, storyId);
		});
	}

	List<HistoryEntry> history(UUID orgId, UUID documentId) {
		return orgTx.inOrg(orgId, Permission.VIEW, () -> {
			analyses.requireDocument(orgId, documentId);
			return jdbc.sql("""
					SELECT id, created_at, change_summary::text AS summary FROM brain.ai_runs
					WHERE organization_id = :orgId AND document_id = :documentId AND change_summary IS NOT NULL
					ORDER BY created_at DESC, id
					LIMIT 20
					""")
				.param("orgId", orgId)
				.param("documentId", documentId)
				.query((row, rowNumber) -> new HistoryEntry(row.getObject("id", UUID.class),
						row.getObject("created_at", OffsetDateTime.class), json.readTree(row.getString("summary"))))
				.list();
		});
	}

	private Map<UUID, Set<UUID>> dependencies(UUID orgId, UUID documentId) {
		Map<UUID, Set<UUID>> edges = new HashMap<>();
		jdbc.sql("""
				SELECT w.story_id, w.depends_on_story_id FROM brain.story_dependencies w
				JOIN brain.story_drafts s ON s.organization_id = w.organization_id AND s.id = w.story_id
				WHERE w.organization_id = :orgId AND s.document_id = :documentId
				""")
			.param("orgId", orgId)
			.param("documentId", documentId)
			.query((row, rowNumber) -> Map.entry(row.getObject("story_id", UUID.class),
					row.getObject("depends_on_story_id", UUID.class)))
			.list()
			.forEach(edge -> edges.computeIfAbsent(edge.getKey(), unused -> new HashSet<>()).add(edge.getValue()));
		return edges;
	}

	private void addDependency(UUID orgId, UUID storyId, UUID prerequisite) {
		jdbc.sql("""
				INSERT INTO brain.story_dependencies (organization_id, story_id, depends_on_story_id)
				VALUES (:orgId, :storyId, :prerequisite)
				""")
			.param("orgId", orgId)
			.param("storyId", storyId)
			.param("prerequisite", prerequisite)
			.update();
	}

	private UUID insert(UUID orgId, UUID projectId, UUID documentId, UUID analysisId, UUID actor, JsonNode story,
			String documentText, String origin) {
		UUID id = UUID.randomUUID();
		JsonNode role = story.get("jobRole");
		UUID jobRoleId = role != null && role.isString() ? jobRoles.findActiveByName(orgId, role.asString().strip()).orElse(null)
				: null;
		List<String> criteria = new ArrayList<>();
		story.get("acceptanceCriteria").forEach(item -> criteria.add(item.asString().strip()));
		ArrayNode quotes = json.createArrayNode();
		JsonNode sourceQuotes = story.get("sourceQuotes");
		if (sourceQuotes != null) {
			for (JsonNode quote : sourceQuotes) {
				if (!quote.asString().isBlank()) {
					quotes.addObject()
						.put("quote", quote.asString().strip())
						.put("verified", QuoteVerifier.isVerified(quote.asString(), documentText));
				}
			}
		}
		// clock_timestamp keeps the generated order, because now() is the same for the whole transaction.
		jdbc.sql("""
				INSERT INTO brain.story_drafts
				    (id, organization_id, project_id, document_id, analysis_id, title, as_a, i_want, so_that,
				     acceptance_criteria, priority, job_role_id, source_quotes, generated_by, created_at, epic, feature,
				     requirement_codes, origin, review_findings)
				VALUES (:id, :orgId, :projectId, :documentId, :analysisId, :title, :asA, :iWant, :soThat,
				        CAST(:criteria AS jsonb), :priority, :jobRoleId, CAST(:quotes AS jsonb), :actor, clock_timestamp(),
				        :epic, :feature, CAST(:codes AS jsonb), :origin, CAST(:findings AS jsonb))
				""")
			.param("id", id)
			.param("orgId", orgId)
			.param("projectId", projectId)
			.param("documentId", documentId)
			.param("analysisId", analysisId)
			.param("title", story.get("title").asString().strip())
			.param("asA", story.get("asA").asString().strip())
			.param("iWant", story.get("iWant").asString().strip())
			.param("soThat", story.get("soThat").asString().strip())
			.param("criteria", json.writeValueAsString(criteria))
			.param("priority", story.get("priority").asString())
			.param("jobRoleId", jobRoleId, Types.OTHER)
			.param("quotes", json.writeValueAsString(quotes))
			.param("actor", actor)
			.param("epic", story.path("epic").asString(null), Types.VARCHAR)
			.param("feature", story.path("feature").asString(null), Types.VARCHAR)
			.param("codes", story.has("requirementIds") ? json.writeValueAsString(story.get("requirementIds")) : "[]")
			.param("origin", origin)
			.param("findings", story.has("findings") ? json.writeValueAsString(story.get("findings")) : "[]")
			.update();
		return id;
	}

	/** Must run inside an organization transaction. The requirements approved stories already deliver. */
	Set<String> deliveredByKeptStories(UUID orgId, UUID documentId) {
		return new LinkedHashSet<>(jdbc.sql("""
				SELECT DISTINCT code
				FROM brain.story_drafts s, jsonb_array_elements_text(s.requirement_codes) AS code
				WHERE s.organization_id = :orgId AND s.document_id = :documentId
				  AND (s.status IN ('APPROVED', 'CONVERTED')
				       OR (s.status = 'DRAFT' AND (s.version > 0 OR s.origin = 'MANUAL')))
				ORDER BY code
				""")
			.param("orgId", orgId)
			.param("documentId", documentId)
			.query(String.class)
			.list());
	}

	/** One module's stories, before they are stored for a possible retry. */
	void validateModule(JsonNode generated) {
		validateGenerated(generated);
		if (!fitsNode(generated.get("epic"), 120)) {
			throw new InvalidAiOutputException();
		}
		for (JsonNode story : generated.get("stories")) {
			if (!fitsNode(story.get("feature"), 120) || !validStrings(story.get("requirementIds"), 1, 30)) {
				throw new InvalidAiOutputException();
			}
		}
	}

	private List<String> keptTitles(UUID orgId, UUID documentId) {
		return jdbc.sql("""
				SELECT title FROM brain.story_drafts
				WHERE organization_id = :orgId AND document_id = :documentId
				  AND (status IN ('APPROVED', 'CONVERTED') OR (status = 'DRAFT' AND (version > 0 OR origin = 'MANUAL')))
				ORDER BY created_at, id
				""")
			.param("orgId", orgId)
			.param("documentId", documentId)
			.query(String.class)
			.list();
	}

	private Target lockTarget(UUID orgId, UUID storyId) {
		return jdbc.sql("""
				SELECT s.status, s.version, s.project_id, s.document_id, d.approver_job_role_id
				FROM brain.story_drafts s
				JOIN brain.requirement_documents d ON d.organization_id = s.organization_id AND d.id = s.document_id
				WHERE s.organization_id = :orgId AND s.id = :id
				FOR UPDATE OF s
				""")
			.param("orgId", orgId)
			.param("id", storyId)
			.query((row, rowNumber) -> new Target(row.getString("status"), row.getLong("version"),
					row.getObject("project_id", UUID.class), row.getObject("document_id", UUID.class),
					row.getObject("approver_job_role_id", UUID.class)))
			.optional()
			.orElseThrow(() -> new NotFoundException("Story not found."));
	}

	/** Must run inside an organization transaction. */
	StoryView load(UUID orgId, UUID storyId) {
		StoryView story = jdbc.sql("SELECT " + COLUMNS + " FROM brain.story_drafts WHERE organization_id = :orgId AND id = :id")
			.param("orgId", orgId)
			.param("id", storyId)
			.query(mapper)
			.single();
		return withReviewAccess(orgId, List.of(story)).get(0);
	}

	/** Uses the same approver rules as a real decision, so the screen never offers a button the API would refuse. */
	private List<StoryView> withReviewAccess(UUID orgId, List<StoryView> items) {
		if (items.isEmpty()) {
			return items;
		}
		UUID actor = currentUser.get().id();
		record DocumentRef(UUID projectId, UUID approverRole) {
		}
		DocumentRef document = jdbc.sql("""
				SELECT project_id, approver_job_role_id FROM brain.requirement_documents
				WHERE organization_id = :orgId AND id = :id
				""")
			.param("orgId", orgId)
			.param("id", items.get(0).documentId())
			.query((row, rowNumber) -> new DocumentRef(row.getObject("project_id", UUID.class),
					row.getObject("approver_job_role_id", UUID.class)))
			.single();
		if (projects.requireStatus(orgId, document.projectId()) == ProjectStatus.ARCHIVED) {
			return items;
		}
		boolean allowSelf = approvalSettings.allowsSelfApproval(orgId);
		Map<UUID, Boolean> eligibleBySubmitter = new HashMap<>();
		return items.stream().map(story -> {
			if (!"DRAFT".equals(story.status())) {
				return story;
			}
			boolean eligible = eligibleBySubmitter.computeIfAbsent(story.generatedBy(), submitter -> team
				.approvers(orgId, document.projectId(), document.approverRole(), submitter, allowSelf)
				.userIds()
				.contains(actor));
			return story.withCanReview(eligible);
		}).toList();
	}

	private static void validate(StoryUpdate update) {
		boolean valid = fits(update.title(), 200) && fits(update.asA(), 300) && fits(update.iWant(), 1000)
				&& fits(update.soThat(), 1000) && update.priority() != null && PRIORITIES.contains(update.priority())
				&& update.acceptanceCriteria() != null && !update.acceptanceCriteria().isEmpty()
				&& update.acceptanceCriteria().size() <= MAX_CRITERIA
				&& update.acceptanceCriteria().stream().allMatch(item -> fits(item, MAX_CRITERION_CHARS));
		if (!valid) {
			throw new UnprocessableException(
					"Fill in every story field, keep them within their limits, and add 1 to 20 acceptance criteria.");
		}
	}

	private static List<JsonNode> validateGenerated(JsonNode generated) {
		JsonNode stories = generated == null ? null : generated.get("stories");
		if (stories == null || !stories.isArray()) {
			throw new InvalidAiOutputException();
		}
		List<JsonNode> result = new ArrayList<>();
		for (JsonNode story : stories) {
			if (!story.isObject() || !fitsNode(story.get("title"), 200) || !fitsNode(story.get("asA"), 300)
					|| !fitsNode(story.get("iWant"), 1000) || !fitsNode(story.get("soThat"), 1000)
					|| !story.path("priority").isString() || !PRIORITIES.contains(story.path("priority").asString())
					|| !validStrings(story.get("acceptanceCriteria"), 1, MAX_CRITERIA)
					|| (story.has("sourceQuotes") && !story.get("sourceQuotes").isNull()
							&& !allStrings(story.get("sourceQuotes")))) {
				throw new InvalidAiOutputException();
			}
			result.add(story);
		}
		return result;
	}

	private static boolean validStrings(JsonNode node, int min, int max) {
		if (node == null || !node.isArray() || node.size() < min || node.size() > max) {
			return false;
		}
		for (JsonNode item : node) {
			if (!fitsNode(item, MAX_CRITERION_CHARS)) {
				return false;
			}
		}
		return true;
	}

	private static boolean allStrings(JsonNode node) {
		if (!node.isArray()) {
			return false;
		}
		for (JsonNode item : node) {
			if (!item.isString()) {
				return false;
			}
		}
		return true;
	}

	private static boolean fitsNode(JsonNode node, int max) {
		return node != null && node.isString() && fits(node.asString(), max);
	}

	private static boolean fits(String value, int max) {
		if (value == null) {
			return false;
		}
		String stripped = value.strip();
		return !stripped.isEmpty() && stripped.length() <= max;
	}

	private static String titleKey(String title) {
		return title.toLowerCase(Locale.ROOT).replaceAll("\\s+", " ").strip();
	}

	record ManualStory(String title, String asA, String iWant, String soThat, List<String> acceptanceCriteria,
			String priority, UUID jobRoleId, String epic, String feature, List<String> requirementCodes) {
	}

	record HistoryEntry(UUID runId, OffsetDateTime createdAt, JsonNode changes) {
	}

	private record Removed(UUID id, String title, String iWant, JsonNode acceptanceCriteria) {
	}

	record StoryInput(UUID analysisId, String summary, List<ClarificationAnswer> answers, List<String> activeJobRoles,
			List<String> rejectionComments, List<String> keptStoryTitles) {
	}

	record StoryUpdate(String title, String asA, String iWant, String soThat, List<String> acceptanceCriteria,
			String priority, UUID jobRoleId, Long version) {
	}

	record StoryView(UUID id, UUID documentId, UUID analysisId, String title, String asA, String iWant, String soThat,
			JsonNode acceptanceCriteria, String priority, UUID jobRoleId, JsonNode sourceQuotes, String status,
			UUID taskId, UUID generatedBy, OffsetDateTime createdAt, OffsetDateTime updatedAt, long version,
			boolean canReview, String epic, String feature, JsonNode requirementCodes, String origin,
			JsonNode reviewFindings, JsonNode dependsOn) {

		StoryView withCanReview(boolean value) {
			return new StoryView(id, documentId, analysisId, title, asA, iWant, soThat, acceptanceCriteria, priority,
					jobRoleId, sourceQuotes, status, taskId, generatedBy, createdAt, updatedAt, version, value, epic,
					feature, requirementCodes, origin, reviewFindings, dependsOn);
		}

	}

	private record Target(String status, long version, UUID projectId, UUID documentId, UUID approverRole) {
	}

}
