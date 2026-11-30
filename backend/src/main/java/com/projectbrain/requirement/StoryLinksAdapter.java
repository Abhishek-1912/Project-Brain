package com.projectbrain.requirement;

import java.util.Collection;
import java.util.HashSet;
import java.util.Set;
import java.util.UUID;

import com.projectbrain.requirement.api.StoryLinks;
import org.springframework.jdbc.core.simple.JdbcClient;
import org.springframework.stereotype.Component;

@Component
class StoryLinksAdapter implements StoryLinks {

	private final JdbcClient jdbc;

	StoryLinksAdapter(JdbcClient jdbc) {
		this.jdbc = jdbc;
	}

	@Override
	public boolean allApproved(UUID orgId, UUID projectId, Collection<UUID> storyIds) {
		Set<UUID> ids = new HashSet<>(storyIds);
		if (ids.isEmpty()) {
			return true;
		}
		return jdbc.sql("""
				SELECT count(*) FROM brain.story_drafts
				WHERE organization_id = :orgId AND project_id = :projectId AND status IN ('APPROVED', 'CONVERTED')
				  AND id IN (:ids)
				""")
			.param("orgId", orgId)
			.param("projectId", projectId)
			.param("ids", ids)
			.query(Long.class)
			.single() == ids.size();
	}

}
