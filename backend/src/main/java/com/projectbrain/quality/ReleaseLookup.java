package com.projectbrain.quality;

import java.util.Optional;
import java.util.UUID;

import com.projectbrain.quality.api.Releases;
import org.springframework.jdbc.core.simple.JdbcClient;
import org.springframework.stereotype.Component;

/** Kept apart from ReleaseService, which depends on the task module that asks this question. */
@Component
class ReleaseLookup implements Releases {

	private final JdbcClient jdbc;

	ReleaseLookup(JdbcClient jdbc) {
		this.jdbc = jdbc;
	}

	@Override
	public Optional<ReleaseRef> signedOffReleaseOf(UUID orgId, UUID taskId) {
		return jdbc.sql("""
				SELECT r.id, r.name FROM brain.release_items i
				JOIN brain.releases r ON r.organization_id = i.organization_id AND r.id = i.release_id
				WHERE i.organization_id = :orgId AND i.task_id = :taskId AND r.status = 'SIGNED_OFF'
				""")
			.param("orgId", orgId)
			.param("taskId", taskId)
			.query((row, n) -> new ReleaseRef(row.getObject("id", UUID.class), row.getString("name")))
			.optional();
	}

	@Override
	public Optional<ReleaseCopy> release(UUID orgId, UUID releaseId) {
		return jdbc.sql("""
				SELECT id, project_id, name, notes, signed_off_at FROM brain.releases
				WHERE organization_id = :orgId AND id = :id
				""")
			.param("orgId", orgId)
			.param("id", releaseId)
			.query((row, n) -> new ReleaseCopy(row.getObject("id", UUID.class), row.getObject("project_id", UUID.class),
					row.getString("name"), row.getString("notes"),
					row.getObject("signed_off_at", java.time.OffsetDateTime.class)))
			.optional();
	}

}
