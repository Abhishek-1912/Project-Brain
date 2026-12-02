package com.projectbrain.requirement;

import java.util.ArrayList;
import java.util.List;
import java.util.UUID;

import com.projectbrain.organization.api.OrgTx;
import com.projectbrain.organization.api.Permission;
import com.projectbrain.requirement.AiServiceClient.RequirementDetail;
import com.projectbrain.requirement.Backlog.Coverage;
import com.projectbrain.requirement.Backlog.Requirement;
import com.projectbrain.requirement.Backlog.Story;
import org.springframework.jdbc.core.simple.JdbcClient;
import org.springframework.stereotype.Service;
import tools.jackson.databind.json.JsonMapper;

@Service
class BacklogService {

	private final OrgTx orgTx;

	private final JdbcClient jdbc;

	private final AnalysisService analyses;

	private final JsonMapper json;

	BacklogService(OrgTx orgTx, JdbcClient jdbc, AnalysisService analyses, JsonMapper json) {
		this.orgTx = orgTx;
		this.jdbc = jdbc;
		this.analyses = analyses;
		this.json = json;
	}

	Coverage coverage(UUID orgId, UUID documentId) {
		return orgTx.inOrg(orgId, Permission.VIEW, () -> {
			analyses.requireDocument(orgId, documentId);
			return check(orgId, documentId);
		});
	}

	/** Must run inside an organization transaction. */
	Coverage check(UUID orgId, UUID documentId) {
		List<Requirement> requirements = jdbc.sql("""
				SELECT code_number, title, category, status, source_changed FROM brain.requirement_items
				WHERE organization_id = :orgId AND document_id = :documentId AND status <> 'DISMISSED'
				ORDER BY code_number
				""")
			.param("orgId", orgId)
			.param("documentId", documentId)
			.query((row, rowNumber) -> new Requirement(RequirementInventoryService.code(row.getInt("code_number")),
					row.getString("title"), row.getString("category"), row.getString("status"),
					row.getBoolean("source_changed")))
			.list();
		List<Story> stories = jdbc.sql("""
				SELECT id, title, status, job_role_id IS NOT NULL AS has_role, requirement_codes::text AS codes,
				       review_findings::text AS findings
				FROM brain.story_drafts
				WHERE organization_id = :orgId AND document_id = :documentId
				ORDER BY created_at, id
				""")
			.param("orgId", orgId)
			.param("documentId", documentId)
			.query((row, rowNumber) -> {
				List<String> codes = new ArrayList<>();
				json.readTree(row.getString("codes")).forEach(code -> codes.add(code.asString()));
				List<String> findings = new ArrayList<>();
				json.readTree(row.getString("findings")).forEach(item -> findings.add(item.path("detail").asString("")));
				return new Story(row.getObject("id", UUID.class), row.getString("title"), row.getString("status"),
						row.getBoolean("has_role"), codes, findings);
			})
			.list();
		return Backlog.check(requirements, stories);
	}

	/** Must run inside an organization transaction. The requirements stories are written from, by module. */
	List<Module> modules(UUID orgId, UUID documentId) {
		record Row(String module, RequirementDetail detail) {
		}
		List<Row> rows = jdbc.sql("""
				SELECT module, code_number, title, description, priority FROM brain.requirement_items
				WHERE organization_id = :orgId AND document_id = :documentId AND status <> 'DISMISSED'
				  AND category <> 'CONSTRAINT'
				ORDER BY module, code_number
				""")
			.param("orgId", orgId)
			.param("documentId", documentId)
			.query((row, rowNumber) -> new Row(row.getString("module"),
					new RequirementDetail(RequirementInventoryService.code(row.getInt("code_number")),
							row.getString("title"), row.getString("description"), row.getString("priority"))))
			.list();
		List<Module> modules = new ArrayList<>();
		for (Row row : rows) {
			modules.add(new Module(row.module(), List.of(row.detail())));
		}
		return modules;
	}

	/** Must run inside an organization transaction. */
	List<String> constraints(UUID orgId, UUID documentId) {
		return jdbc.sql("""
				SELECT left(title || ': ' || description, 2500) FROM brain.requirement_items
				WHERE organization_id = :orgId AND document_id = :documentId AND category = 'CONSTRAINT'
				  AND status <> 'DISMISSED'
				ORDER BY code_number
				LIMIT 80
				""")
			.param("orgId", orgId)
			.param("documentId", documentId)
			.query(String.class)
			.list();
	}

	record Module(String name, List<RequirementDetail> requirements) {
	}

}
