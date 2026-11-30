package com.projectbrain.knowledge;

import java.util.Collection;
import java.util.HashSet;
import java.util.Set;
import java.util.UUID;

import com.projectbrain.knowledge.api.NoteLinks;
import org.springframework.jdbc.core.simple.JdbcClient;
import org.springframework.stereotype.Component;

@Component
class NoteLinksAdapter implements NoteLinks {

	private final JdbcClient jdbc;

	NoteLinksAdapter(JdbcClient jdbc) {
		this.jdbc = jdbc;
	}

	@Override
	public boolean allInProject(UUID orgId, UUID projectId, Collection<UUID> noteIds) {
		Set<UUID> ids = new HashSet<>(noteIds);
		if (ids.isEmpty()) {
			return true;
		}
		return jdbc.sql("""
				SELECT count(*) FROM brain.knowledge_notes
				WHERE organization_id = :orgId AND project_id = :projectId AND id IN (:ids)
				""")
			.param("orgId", orgId)
			.param("projectId", projectId)
			.param("ids", ids)
			.query(Long.class)
			.single() == ids.size();
	}

}
