package com.projectbrain.task;

import java.sql.ResultSet;
import java.sql.SQLException;
import java.time.OffsetDateTime;
import java.util.Arrays;
import java.util.List;
import java.util.Optional;
import java.util.UUID;

import com.projectbrain.task.api.ContractInputs;
import com.projectbrain.task.api.TaskContract;
import com.projectbrain.task.api.TaskContractReader;
import org.springframework.jdbc.core.simple.JdbcClient;
import org.springframework.stereotype.Component;
import tools.jackson.databind.json.JsonMapper;

/** Every method must run inside an organization transaction. */
@Component
class TaskContractStore implements TaskContractReader {

	private static final String SELECT = """
			SELECT id, task_id, version, goal, acceptance_criteria::text AS criteria, inputs::text AS inputs, output_kind,
			       checks, created_by, created_at
			FROM brain.task_contracts
			WHERE organization_id = :orgId AND task_id = :taskId
			""";

	private final JdbcClient jdbc;

	private final JsonMapper json;

	TaskContractStore(JdbcClient jdbc, JsonMapper json) {
		this.jdbc = jdbc;
		this.json = json;
	}

	@Override
	public Optional<TaskContract> current(UUID orgId, UUID taskId) {
		return jdbc.sql(SELECT + " ORDER BY version DESC LIMIT 1")
			.param("orgId", orgId)
			.param("taskId", taskId)
			.query((row, rowNumber) -> map(row))
			.optional();
	}

	@Override
	public Optional<TaskContract> version(UUID orgId, UUID taskId, int version) {
		return jdbc.sql(SELECT + " AND version = :version")
			.param("orgId", orgId)
			.param("taskId", taskId)
			.param("version", version)
			.query((row, rowNumber) -> map(row))
			.optional();
	}

	/** Newest first. */
	List<TaskContract> versions(UUID orgId, UUID taskId) {
		return jdbc.sql(SELECT + " ORDER BY version DESC")
			.param("orgId", orgId)
			.param("taskId", taskId)
			.query((row, rowNumber) -> map(row))
			.list();
	}

	/** Saves the next version. The caller holds the task, so two saves cannot take the same number. */
	TaskContract add(UUID orgId, UUID projectId, UUID taskId, String goal, List<String> criteria, ContractInputs inputs,
			String outputKind, List<String> checks, UUID actor) {
		jdbc.sql("""
				INSERT INTO brain.task_contracts (id, organization_id, project_id, task_id, version, goal,
				    acceptance_criteria, inputs, output_kind, checks, created_by)
				SELECT :id, :orgId, :projectId, :taskId, COALESCE(MAX(version), 0) + 1, :goal, CAST(:criteria AS jsonb),
				       CAST(:inputs AS jsonb), :outputKind, string_to_array(:checks, ','), :actor
				FROM brain.task_contracts
				WHERE organization_id = :orgId AND task_id = :taskId
				""")
			.param("id", UUID.randomUUID())
			.param("orgId", orgId)
			.param("projectId", projectId)
			.param("taskId", taskId)
			.param("goal", goal)
			.param("criteria", json.writeValueAsString(criteria))
			.param("inputs", json.writeValueAsString(inputs))
			.param("outputKind", outputKind)
			.param("checks", String.join(",", checks))
			.param("actor", actor)
			.update();
		return current(orgId, taskId).orElseThrow();
	}

	private TaskContract map(ResultSet row) throws SQLException {
		return new TaskContract(row.getObject("id", UUID.class), row.getObject("task_id", UUID.class),
				row.getInt("version"), row.getString("goal"),
				Arrays.asList(json.readValue(row.getString("criteria"), String[].class)),
				json.readValue(row.getString("inputs"), ContractInputs.class), row.getString("output_kind"),
				List.of((String[]) row.getArray("checks").getArray()), row.getObject("created_by", UUID.class),
				row.getObject("created_at", OffsetDateTime.class).toInstant());
	}

}
