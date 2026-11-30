package com.projectbrain.delivery;

import java.time.Instant;
import java.util.UUID;

import jakarta.validation.Valid;
import jakarta.validation.constraints.NotNull;
import jakarta.validation.constraints.Pattern;
import jakarta.validation.constraints.Positive;
import org.springframework.http.HttpStatus;
import org.springframework.web.bind.annotation.DeleteMapping;
import org.springframework.web.bind.annotation.GetMapping;
import org.springframework.web.bind.annotation.PathVariable;
import org.springframework.web.bind.annotation.PostMapping;
import org.springframework.web.bind.annotation.PutMapping;
import org.springframework.web.bind.annotation.RequestBody;
import org.springframework.web.bind.annotation.RequestMapping;
import org.springframework.web.bind.annotation.ResponseStatus;
import org.springframework.web.bind.annotation.RestController;

@RestController
@RequestMapping("/api/v1/organizations/{orgId}/projects/{projectId}/repository")
class RepositoryController {

	/** GitHub owner and repository names: letters, digits, '.', '_' and '-', not '.' or '..'. */
	static final String NAME = "^(?!\\.{1,2}$)[A-Za-z0-9_.-]{1,100}$";

	private final RepositoryService repositories;

	RepositoryController(RepositoryService repositories) {
		this.repositories = repositories;
	}

	@GetMapping
	RepositoryView get(@PathVariable UUID orgId, @PathVariable UUID projectId) {
		return repositories.get(orgId, projectId);
	}

	@PutMapping
	RepositoryView link(@PathVariable UUID orgId, @PathVariable UUID projectId,
			@Valid @RequestBody LinkRequest request) {
		return repositories.link(orgId, projectId, request);
	}

	@PostMapping("/recheck")
	RepositoryView recheck(@PathVariable UUID orgId, @PathVariable UUID projectId,
			@Valid @RequestBody RecheckRequest request) {
		return repositories.recheck(orgId, projectId, request);
	}

	@DeleteMapping
	@ResponseStatus(HttpStatus.NO_CONTENT)
	void unlink(@PathVariable UUID orgId, @PathVariable UUID projectId) {
		repositories.unlink(orgId, projectId);
	}

	record RepositoryView(boolean configured, boolean linked, String owner, String name, String defaultBranch,
			Instant linkedAt, String installUrl) {
	}

	record LinkRequest(@NotNull @Pattern(regexp = NAME) String owner, @NotNull @Pattern(regexp = NAME) String name,
			@NotNull @Positive Long installationId) {
	}

	record RecheckRequest(@Pattern(regexp = NAME) String owner, @Pattern(regexp = NAME) String name,
			@Positive Long installationId) {
	}

}
