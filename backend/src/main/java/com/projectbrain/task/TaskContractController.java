package com.projectbrain.task;

import java.util.List;
import java.util.UUID;

import com.projectbrain.task.api.ContractInputs;
import com.projectbrain.task.api.TaskContract;
import jakarta.validation.Valid;
import jakarta.validation.constraints.AssertTrue;
import jakarta.validation.constraints.NotBlank;
import jakarta.validation.constraints.NotNull;
import jakarta.validation.constraints.Pattern;
import jakarta.validation.constraints.Size;
import org.springframework.http.HttpStatus;
import org.springframework.web.bind.annotation.GetMapping;
import org.springframework.web.bind.annotation.PathVariable;
import org.springframework.web.bind.annotation.PutMapping;
import org.springframework.web.bind.annotation.RequestBody;
import org.springframework.web.bind.annotation.RequestMapping;
import org.springframework.web.bind.annotation.ResponseStatus;
import org.springframework.web.bind.annotation.RestController;

@RestController
@RequestMapping("/api/v1/organizations/{orgId}/tasks/{taskId}/contract")
class TaskContractController {

	private final TaskContractService contracts;

	TaskContractController(TaskContractService contracts) {
		this.contracts = contracts;
	}

	@GetMapping
	TaskContract current(@PathVariable UUID orgId, @PathVariable UUID taskId) {
		return contracts.current(orgId, taskId);
	}

	@GetMapping("/versions")
	List<TaskContract> versions(@PathVariable UUID orgId, @PathVariable UUID taskId) {
		return contracts.versions(orgId, taskId);
	}

	@PutMapping
	@ResponseStatus(HttpStatus.CREATED)
	TaskContract save(@PathVariable UUID orgId, @PathVariable UUID taskId,
			@Valid @RequestBody ContractRequest request) {
		return contracts.save(orgId, taskId, request);
	}

	record ContractRequest(@NotBlank @Size(max = 2000) String goal,
			@NotNull @Size(min = 1, max = 20) List<@NotBlank @Size(max = 1000) String> acceptanceCriteria,
			ContractInputs inputs, @NotNull @Pattern(regexp = TaskContract.OUTPUT_KIND_PATTERN) String outputKind) {

		@AssertTrue(message = "Link at most 20 stories, 10 sections, 20 notes and 5 searches of up to 200 characters.")
		boolean isInputsWithinLimits() {
			return inputs == null || inputs.storyIds().size() <= 20 && inputs.architectureSections().size() <= 10
					&& inputs.noteIds().size() <= 20 && inputs.searches().size() <= 5
					&& inputs.searches().stream().allMatch(search -> !search.isBlank() && search.length() <= 200);
		}

	}

}
