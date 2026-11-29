package com.projectbrain.task.api;

import java.util.List;
import java.util.UUID;

/** Links, not copied text. An agent reads them through its tools when it runs. */
public record ContractInputs(List<UUID> storyIds, List<String> architectureSections, List<UUID> noteIds,
		List<String> searches) {

	public ContractInputs {
		storyIds = storyIds == null ? List.of() : List.copyOf(storyIds);
		architectureSections = architectureSections == null ? List.of() : List.copyOf(architectureSections);
		noteIds = noteIds == null ? List.of() : List.copyOf(noteIds);
		searches = searches == null ? List.of() : List.copyOf(searches);
	}

}
