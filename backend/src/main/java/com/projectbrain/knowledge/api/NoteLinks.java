package com.projectbrain.knowledge.api;

import java.util.Collection;
import java.util.UUID;

public interface NoteLinks {

	/** True when every id is a note of this project. Must run inside an organization transaction. */
	boolean allInProject(UUID orgId, UUID projectId, Collection<UUID> noteIds);

}
