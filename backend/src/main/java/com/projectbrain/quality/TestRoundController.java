package com.projectbrain.quality;

import java.util.Optional;
import java.util.UUID;

import com.projectbrain.quality.TestRoundService.CaseEdit;
import com.projectbrain.quality.TestRoundService.SignOff;
import com.projectbrain.quality.TestRoundService.TestRounds;
import com.projectbrain.quality.api.RoundView;
import jakarta.validation.Valid;
import jakarta.validation.constraints.Min;
import jakarta.validation.constraints.NotBlank;
import jakarta.validation.constraints.NotNull;
import jakarta.validation.constraints.Pattern;
import jakarta.validation.constraints.Size;
import org.springframework.web.bind.annotation.DeleteMapping;
import org.springframework.web.bind.annotation.GetMapping;
import org.springframework.web.bind.annotation.PatchMapping;
import org.springframework.web.bind.annotation.PathVariable;
import org.springframework.web.bind.annotation.PostMapping;
import org.springframework.web.bind.annotation.PutMapping;
import org.springframework.web.bind.annotation.RequestBody;
import org.springframework.web.bind.annotation.RequestMapping;
import org.springframework.web.bind.annotation.RestController;

@RestController
@RequestMapping("/api/v1/organizations/{orgId}/tasks/{taskId}/test-rounds")
class TestRoundController {

	private final TestRoundService rounds;

	TestRoundController(TestRoundService rounds) {
		this.rounds = rounds;
	}

	@GetMapping
	TestRounds list(@PathVariable UUID orgId, @PathVariable UUID taskId) {
		return rounds.rounds(orgId, taskId);
	}

	@PostMapping("/current/cases")
	RoundView addCase(@PathVariable UUID orgId, @PathVariable UUID taskId, @Valid @RequestBody NewCaseRequest request) {
		return rounds.addCase(orgId, taskId, request.title(), request.steps(), request.expectedResult());
	}

	@PatchMapping("/current/cases/{caseId}")
	RoundView editCase(@PathVariable UUID orgId, @PathVariable UUID taskId, @PathVariable UUID caseId,
			@Valid @RequestBody CasePatch request) {
		return rounds.editCase(orgId, taskId, caseId, request.toEdit());
	}

	@DeleteMapping("/current/cases/{caseId}")
	RoundView deleteCase(@PathVariable UUID orgId, @PathVariable UUID taskId, @PathVariable UUID caseId) {
		return rounds.deleteCase(orgId, taskId, caseId);
	}

	@PutMapping("/current/cases/{caseId}/result")
	RoundView result(@PathVariable UUID orgId, @PathVariable UUID taskId, @PathVariable UUID caseId,
			@Valid @RequestBody ResultRequest request) {
		return rounds.setResult(orgId, taskId, caseId, request.result(), request.note());
	}

	@PostMapping("/current/sign-off")
	RoundView signOff(@PathVariable UUID orgId, @PathVariable UUID taskId, @Valid @RequestBody SignOffRequest request) {
		return rounds.signOff(orgId, taskId,
				new SignOff(request.outcome(), request.note(), request.headSha(), request.version()));
	}

	record NewCaseRequest(@NotBlank @Size(max = 200) String title, @Size(max = 4000) String steps,
			@Size(max = 4000) String expectedResult) {
	}

	record ResultRequest(@NotNull @Pattern(regexp = "PENDING|PASS|FAIL|SKIP") String result,
			@Size(max = 4000) String note) {
	}

	record SignOffRequest(@NotNull @Pattern(regexp = "PASSED|FAILED") String outcome, @Size(max = 4000) String note,
			@Pattern(regexp = "[0-9a-f]{7,64}") String headSha, @NotNull Long version) {
	}

	/** Setters record presence, so an explicit null clears steps or the expected result. */
	static class CasePatch {

		private @Size(min = 1, max = 200) @Pattern(regexp = "(?s).*\\S.*") String title;

		private Optional<@Size(max = 4000) String> steps;

		private Optional<@Size(max = 4000) String> expectedResult;

		private @Min(0) Integer position;

		public void setTitle(String title) {
			this.title = title;
		}

		public void setSteps(String steps) {
			this.steps = Optional.ofNullable(steps);
		}

		public void setExpectedResult(String expectedResult) {
			this.expectedResult = Optional.ofNullable(expectedResult);
		}

		public void setPosition(Integer position) {
			this.position = position;
		}

		CaseEdit toEdit() {
			return new CaseEdit(title, steps, expectedResult, position);
		}

	}

}
