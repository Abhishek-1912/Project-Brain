package com.projectbrain.task;

import java.util.Collection;
import java.util.List;
import java.util.Map;
import java.util.Optional;
import java.util.UUID;
import java.util.stream.Collectors;

import com.projectbrain.delivery.api.PullRequestReader;
import com.projectbrain.quality.api.RoundView;
import com.projectbrain.task.api.TaskReleases;
import org.springframework.jdbc.core.simple.JdbcClient;
import org.springframework.stereotype.Component;

@Component
class TaskReleasesAdapter implements TaskReleases {

	private static final String SELECT = """
			SELECT id, title, task_type, severity, status FROM brain.tasks
			WHERE organization_id = :orgId AND project_id = :projectId
			""";

	private final TaskRepository tasks;

	private final JdbcClient jdbc;

	private final TestingRules testing;

	private final PullRequestReader pullRequests;

	TaskReleasesAdapter(TaskRepository tasks, JdbcClient jdbc, TestingRules testing, PullRequestReader pullRequests) {
		this.tasks = tasks;
		this.jdbc = jdbc;
		this.testing = testing;
		this.pullRequests = pullRequests;
	}

	@Override
	public List<ReleaseTask> done(UUID orgId, UUID projectId) {
		return query(orgId, projectId, "AND status = 'DONE' ORDER BY created_at DESC, id");
	}

	@Override
	public List<ReleaseTask> openDefects(UUID orgId, UUID projectId) {
		return query(orgId, projectId, """
				AND task_type = 'DEFECT' AND status <> 'DONE'
				ORDER BY array_position(ARRAY['CRITICAL', 'HIGH', 'MEDIUM', 'LOW'], severity), created_at DESC, id
				""");
	}

	@Override
	public List<ReleaseTask> find(UUID orgId, UUID projectId, Collection<UUID> taskIds) {
		if (taskIds.isEmpty()) {
			return List.of();
		}
		return jdbc.sql(SELECT + " AND id IN (:ids) ORDER BY created_at, id")
			.param("orgId", orgId)
			.param("projectId", projectId)
			.param("ids", taskIds)
			.query((row, n) -> new ReleaseTask(row.getObject("id", UUID.class), row.getString("title"),
					row.getString("task_type"), row.getString("severity"), row.getString("status")))
			.list();
	}

	@Override
	public List<ReleaseTask> lock(UUID orgId, UUID projectId, Collection<UUID> taskIds) {
		// Always in the same order, so two releases locking the same tasks cannot deadlock.
		taskIds.stream().sorted().forEach(id -> tasks.lockByOrganizationIdAndId(orgId, id));
		return find(orgId, projectId, taskIds);
	}

	@Override
	public Map<UUID, String> descriptions(UUID orgId, Collection<UUID> taskIds) {
		if (taskIds.isEmpty()) {
			return Map.of();
		}
		return jdbc.sql("""
				SELECT id, description FROM brain.tasks
				WHERE organization_id = :orgId AND id IN (:ids) AND description IS NOT NULL
				""")
			.param("orgId", orgId)
			.param("ids", taskIds)
			.query((row, n) -> Map.entry(row.getObject("id", UUID.class), row.getString("description")))
			.list()
			.stream()
			.collect(Collectors.toMap(Map.Entry::getKey, Map.Entry::getValue));
	}

	@Override
	public boolean testedForRelease(UUID orgId, UUID taskId) {
		Task task = tasks.findByOrganizationIdAndId(orgId, taskId).orElseThrow();
		Optional<RoundView> latest = testing.latest(orgId, taskId);
		if (latest.isEmpty() || "CANCELLED".equals(latest.get().status())) {
			return !testing.requiresTesting(orgId, task);
		}
		RoundView round = latest.get();
		if (!"PASSED".equals(round.status())) {
			return false;
		}
		return round.testedSha() == null || pullRequests.forTask(orgId, taskId)
			.filter(pr -> "MERGED".equals(pr.state()))
			.map(pr -> pr.headSha().equals(round.testedSha()))
			.orElse(true);
	}

	private List<ReleaseTask> query(UUID orgId, UUID projectId, String rest) {
		return jdbc.sql(SELECT + rest)
			.param("orgId", orgId)
			.param("projectId", projectId)
			.query((row, n) -> new ReleaseTask(row.getObject("id", UUID.class), row.getString("title"),
					row.getString("task_type"), row.getString("severity"), row.getString("status")))
			.list();
	}

}
