package com.projectbrain.quality;

import java.util.List;
import java.util.Optional;
import java.util.UUID;

import com.projectbrain.quality.ReleaseService.ReleaseDetail;
import com.projectbrain.quality.ReleaseService.ReleaseSummary;
import com.projectbrain.task.api.TaskReleases.ReleaseTask;
import jakarta.validation.Valid;
import jakarta.validation.constraints.NotBlank;
import jakarta.validation.constraints.NotNull;
import jakarta.validation.constraints.Pattern;
import jakarta.validation.constraints.Size;
import org.springframework.http.HttpStatus;
import org.springframework.web.bind.annotation.DeleteMapping;
import org.springframework.web.bind.annotation.GetMapping;
import org.springframework.web.bind.annotation.PatchMapping;
import org.springframework.web.bind.annotation.PathVariable;
import org.springframework.web.bind.annotation.PostMapping;
import org.springframework.web.bind.annotation.PutMapping;
import org.springframework.web.bind.annotation.RequestBody;
import org.springframework.web.bind.annotation.RequestMapping;
import org.springframework.web.bind.annotation.ResponseStatus;
import org.springframework.web.bind.annotation.RestController;

@RestController
@RequestMapping("/api/v1/organizations/{orgId}")
class ReleaseController {

	private final ReleaseService releases;

	ReleaseController(ReleaseService releases) {
		this.releases = releases;
	}

	@GetMapping("/projects/{projectId}/releases")
	List<ReleaseSummary> list(@PathVariable UUID orgId, @PathVariable UUID projectId) {
		return releases.list(orgId, projectId);
	}

	@GetMapping("/projects/{projectId}/releases/available-items")
	List<ReleaseTask> available(@PathVariable UUID orgId, @PathVariable UUID projectId) {
		return releases.available(orgId, projectId);
	}

	@PostMapping("/projects/{projectId}/releases")
	@ResponseStatus(HttpStatus.CREATED)
	ReleaseDetail create(@PathVariable UUID orgId, @PathVariable UUID projectId,
			@Valid @RequestBody CreateRequest request) {
		return releases.create(orgId, projectId, request.name());
	}

	@GetMapping("/releases/{releaseId}")
	ReleaseDetail get(@PathVariable UUID orgId, @PathVariable UUID releaseId) {
		return releases.get(orgId, releaseId);
	}

	@PatchMapping("/releases/{releaseId}")
	ReleaseDetail update(@PathVariable UUID orgId, @PathVariable UUID releaseId,
			@Valid @RequestBody PatchRequest request) {
		return releases.update(orgId, releaseId, request.name, request.notes, request.version);
	}

	@DeleteMapping("/releases/{releaseId}")
	@ResponseStatus(HttpStatus.NO_CONTENT)
	void delete(@PathVariable UUID orgId, @PathVariable UUID releaseId) {
		releases.delete(orgId, releaseId);
	}

	@PutMapping("/releases/{releaseId}/items")
	ReleaseDetail items(@PathVariable UUID orgId, @PathVariable UUID releaseId,
			@Valid @RequestBody ItemsRequest request) {
		return releases.setItems(orgId, releaseId, request.taskIds(), request.version());
	}

	@PostMapping("/releases/{releaseId}/notes/draft")
	NotesView draft(@PathVariable UUID orgId, @PathVariable UUID releaseId) {
		return new NotesView(releases.draftNotes(orgId, releaseId));
	}

	@PostMapping("/releases/{releaseId}/notes/improve")
	NotesView improve(@PathVariable UUID orgId, @PathVariable UUID releaseId,
			@Valid @RequestBody ImproveRequest request) {
		return new NotesView(releases.improveNotes(orgId, releaseId, request.draft()));
	}

	@PostMapping("/releases/{releaseId}/sign-off")
	ReleaseDetail signOff(@PathVariable UUID orgId, @PathVariable UUID releaseId,
			@Valid @RequestBody SignOffRequest request) {
		return releases.signOff(orgId, releaseId, request.confirmOpenDefects(), request.version());
	}

	@PostMapping("/releases/{releaseId}/github/retry")
	ReleaseDetail retry(@PathVariable UUID orgId, @PathVariable UUID releaseId) {
		return releases.retry(orgId, releaseId);
	}

	record CreateRequest(@NotBlank @Size(max = 80) String name) {
	}

	record ItemsRequest(@NotNull @Size(max = 500) List<@NotNull UUID> taskIds, @NotNull Long version) {
	}

	record SignOffRequest(boolean confirmOpenDefects, @NotNull Long version) {
	}

	record NotesView(String notes) {
	}

	record ImproveRequest(@NotBlank @Size(max = 50000) String draft) {
	}

	/** Setters record presence, so an explicit null clears the notes. */
	static class PatchRequest {

		@Size(min = 1, max = 80)
		@Pattern(regexp = "(?s).*\\S.*")
		private String name;

		private Optional<@Size(max = 50000) String> notes;

		@NotNull
		private Long version;

		public void setName(String name) {
			this.name = name;
		}

		public void setNotes(String notes) {
			this.notes = Optional.ofNullable(notes);
		}

		public void setVersion(Long version) {
			this.version = version;
		}

	}

}
