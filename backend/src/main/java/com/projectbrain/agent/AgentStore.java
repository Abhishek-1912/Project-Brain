package com.projectbrain.agent;

import java.math.BigDecimal;
import java.sql.ResultSet;
import java.sql.SQLException;
import java.time.OffsetDateTime;
import java.util.List;
import java.util.Optional;
import java.util.UUID;

import com.projectbrain.agent.api.AgentDefinition;
import com.projectbrain.agent.api.AgentVersion;
import org.springframework.jdbc.core.RowMapper;
import org.springframework.jdbc.core.simple.JdbcClient;
import org.springframework.stereotype.Component;

/** Every method must run inside an organization transaction. */
@Component
class AgentStore {

	private static final String DEFINITION_COLUMNS = """
			d.id, d.key, d.name, d.description, d.approver_job_role_id, d.is_standard, d.active, d.current_version_id
			""";

	private static final String VERSION_COLUMNS = """
			v.id, v.agent_id, v.version, v.role_prompt, v.playbook, v.allowed_tools, v.provider, v.model,
			v.max_tokens_per_run, v.max_cost_usd_per_run, v.max_steps, v.output_kind, v.output_kinds, v.created_by,
			v.created_at
			""";

	/** Standard agents in the order a project uses them, then custom agents by name. */
	private static final String ORDER = """
			 ORDER BY array_position(ARRAY['PROJECT_MANAGER', 'ARCHITECT', 'BACKEND', 'FRONTEND', 'QA', 'DEVOPS'], d.key)
			          NULLS LAST, lower(d.name), d.id
			""";

	private static final RowMapper<AgentDefinition> DEFINITION = (row, rowNumber) -> new AgentDefinition(
			row.getObject("id", UUID.class), row.getString("key"), row.getString("name"),
			row.getString("description"), row.getObject("approver_job_role_id", UUID.class),
			row.getBoolean("is_standard"), row.getBoolean("active"),
			row.getObject("current_version_id", UUID.class));

	private static final RowMapper<AgentVersion> VERSION = (row, rowNumber) -> new AgentVersion(
			row.getObject("id", UUID.class), row.getObject("agent_id", UUID.class), row.getInt("version"),
			row.getString("role_prompt"), row.getString("playbook"), tools(row), row.getString("provider"),
			row.getString("model"), row.getInt("max_tokens_per_run"), row.getBigDecimal("max_cost_usd_per_run"),
			row.getInt("max_steps"), row.getString("output_kind"),
			List.of((String[]) row.getArray("output_kinds").getArray()), row.getObject("created_by", UUID.class),
			row.getObject("created_at", OffsetDateTime.class));

	private final JdbcClient jdbc;

	AgentStore(JdbcClient jdbc) {
		this.jdbc = jdbc;
	}

	List<AgentDefinition> list(UUID orgId) {
		return jdbc.sql("SELECT " + DEFINITION_COLUMNS
				+ " FROM brain.agent_definitions d WHERE d.organization_id = :orgId" + ORDER)
			.param("orgId", orgId)
			.query(DEFINITION)
			.list();
	}

	List<AgentDefinition> activeForJobRole(UUID orgId, UUID jobRoleId) {
		return jdbc.sql("SELECT " + DEFINITION_COLUMNS + """
				 FROM brain.agent_definitions d
				WHERE d.organization_id = :orgId AND d.approver_job_role_id = :jobRoleId AND d.active
				  AND d.current_version_id IS NOT NULL
				""" + ORDER)
			.param("orgId", orgId)
			.param("jobRoleId", jobRoleId)
			.query(DEFINITION)
			.list();
	}

	Optional<AgentDefinition> find(UUID orgId, UUID agentId) {
		return find(orgId, agentId, "");
	}

	/** Holds the agent until the transaction ends, so two changes cannot take the same version number. */
	Optional<AgentDefinition> lock(UUID orgId, UUID agentId) {
		return find(orgId, agentId, " FOR UPDATE");
	}

	Optional<AgentDefinition> activeByKey(UUID orgId, String key) {
		return jdbc.sql("SELECT " + DEFINITION_COLUMNS
				+ " FROM brain.agent_definitions d WHERE d.organization_id = :orgId AND d.key = :key AND d.active")
			.param("orgId", orgId)
			.param("key", key)
			.query(DEFINITION)
			.optional();
	}

	private Optional<AgentDefinition> find(UUID orgId, UUID agentId, String lock) {
		return jdbc.sql("SELECT " + DEFINITION_COLUMNS
				+ " FROM brain.agent_definitions d WHERE d.organization_id = :orgId AND d.id = :id" + lock)
			.param("orgId", orgId)
			.param("id", agentId)
			.query(DEFINITION)
			.optional();
	}

	Optional<AgentVersion> version(UUID orgId, UUID versionId) {
		return jdbc.sql("SELECT " + VERSION_COLUMNS
				+ " FROM brain.agent_definition_versions v WHERE v.organization_id = :orgId AND v.id = :id")
			.param("orgId", orgId)
			.param("id", versionId)
			.query(VERSION)
			.optional();
	}

	/** Newest first. */
	List<AgentVersion> versions(UUID orgId, UUID agentId) {
		return jdbc.sql("SELECT " + VERSION_COLUMNS + """
				 FROM brain.agent_definition_versions v
				WHERE v.organization_id = :orgId AND v.agent_id = :agentId
				ORDER BY v.version DESC
				""")
			.param("orgId", orgId)
			.param("agentId", agentId)
			.query(VERSION)
			.list();
	}

	/** Returns false when the organization already has an agent with this key. */
	boolean insertDefinition(UUID id, UUID orgId, String key, String name, String description, UUID jobRoleId,
			boolean standard, UUID actor) {
		return jdbc.sql("""
				INSERT INTO brain.agent_definitions
				    (id, organization_id, key, name, description, approver_job_role_id, is_standard, created_by)
				VALUES (:id, :orgId, :key, :name, :description, :jobRoleId, :standard, :actor)
				ON CONFLICT (organization_id, key) DO NOTHING
				""")
			.param("id", id)
			.param("orgId", orgId)
			.param("key", key)
			.param("name", name)
			.param("description", description)
			.param("jobRoleId", jobRoleId)
			.param("standard", standard)
			.param("actor", actor)
			.update() == 1;
	}

	/** Saves the next version and makes it current. Lock the agent first unless it was just created. */
	AgentVersion addVersion(UUID orgId, UUID agentId, Setup setup, UUID actor) {
		UUID id = UUID.randomUUID();
		jdbc.sql("""
				INSERT INTO brain.agent_definition_versions
				    (id, organization_id, agent_id, version, role_prompt, playbook, allowed_tools, provider, model,
				     max_tokens_per_run, max_cost_usd_per_run, max_steps, output_kind, output_kinds, created_by)
				SELECT :id, :orgId, :agentId, COALESCE(MAX(version), 0) + 1, :rolePrompt, :playbook,
				       string_to_array(:tools, ','), :provider, :model, :maxTokens, :maxCost, :maxSteps, :outputKind,
				       string_to_array(:outputKinds, ','), :actor
				FROM brain.agent_definition_versions
				WHERE organization_id = :orgId AND agent_id = :agentId
				""")
			.param("id", id)
			.param("orgId", orgId)
			.param("agentId", agentId)
			.param("rolePrompt", setup.rolePrompt())
			.param("playbook", setup.playbook())
			.param("tools", String.join(",", setup.allowedTools()))
			.param("provider", setup.provider())
			.param("model", setup.model())
			.param("maxTokens", setup.maxTokensPerRun())
			.param("maxCost", setup.maxCostUsdPerRun())
			.param("maxSteps", setup.maxSteps())
			.param("outputKind", setup.outputKind())
			.param("outputKinds", String.join(",", setup.outputKinds()))
			.param("actor", actor)
			.update();
		jdbc.sql("""
				UPDATE brain.agent_definitions SET current_version_id = :versionId
				WHERE organization_id = :orgId AND id = :id
				""")
			.param("versionId", id)
			.param("orgId", orgId)
			.param("id", agentId)
			.update();
		return version(orgId, id).orElseThrow();
	}

	void update(UUID orgId, AgentDefinition agent) {
		jdbc.sql("""
				UPDATE brain.agent_definitions
				SET name = :name, description = :description, approver_job_role_id = :jobRoleId, active = :active
				WHERE organization_id = :orgId AND id = :id
				""")
			.param("name", agent.name())
			.param("description", agent.description())
			.param("jobRoleId", agent.approverJobRoleId())
			.param("active", agent.active())
			.param("orgId", orgId)
			.param("id", agent.id())
			.update();
	}

	private static List<String> tools(ResultSet row) throws SQLException {
		return List.of((String[]) row.getArray("allowed_tools").getArray());
	}

	/** A validated version to save. */
	record Setup(String rolePrompt, String playbook, List<String> allowedTools, String provider, String model,
			int maxTokensPerRun, BigDecimal maxCostUsdPerRun, int maxSteps, String outputKind,
			List<String> outputKinds) {
	}

}
