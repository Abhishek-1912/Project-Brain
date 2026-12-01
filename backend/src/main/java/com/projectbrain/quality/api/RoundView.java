package com.projectbrain.quality.api;

import java.time.OffsetDateTime;
import java.util.List;
import java.util.UUID;

/** One testing round of a task with its test cases in order. */
public record RoundView(UUID id, int number, String status, String testedSha, String startSha, UUID qaRunId,
		String qaBaseSha, Integer testsPassed, Integer testsFailed, Integer testsSkipped, Boolean lintPassed,
		String outputTail, String note, UUID signedOffBy, OffsetDateTime signedOffAt, OffsetDateTime createdAt,
		long version, List<CaseView> cases) {

	public record CaseView(UUID id, int position, String title, String steps, String expectedResult, String result,
			String resultNote, String source, UUID updatedBy, OffsetDateTime updatedAt) {
	}

}
