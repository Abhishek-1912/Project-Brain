package com.projectbrain.task.api;

import java.time.Instant;
import java.util.List;
import java.util.UUID;

/** What a task asks for and how its result is checked. Saved versions never change. */
public record TaskContract(UUID id, UUID taskId, int version, String goal, List<String> acceptanceCriteria,
		ContractInputs inputs, String outputKind, List<String> checks, UUID createdBy, Instant createdAt) {

	public static final String OUTPUT_KIND_PATTERN = "PLAN|DRAFT_CODE|TEST_CASES|DESIGN_NOTES|RELEASE_STEPS|TASK_BREAKDOWN|DOCUMENT|CODE_CHANGE";

}
