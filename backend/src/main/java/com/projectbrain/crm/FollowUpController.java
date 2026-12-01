package com.projectbrain.crm;

import java.time.LocalDate;
import java.time.OffsetDateTime;
import java.util.UUID;

import com.projectbrain.crm.CrmViews.FollowUpView;
import jakarta.validation.Valid;
import jakarta.validation.constraints.NotBlank;
import jakarta.validation.constraints.NotNull;
import jakarta.validation.constraints.Pattern;
import jakarta.validation.constraints.Size;
import org.springframework.http.HttpStatus;
import org.springframework.web.bind.annotation.GetMapping;
import org.springframework.web.bind.annotation.PathVariable;
import org.springframework.web.bind.annotation.PostMapping;
import org.springframework.web.bind.annotation.RequestBody;
import org.springframework.web.bind.annotation.RequestMapping;
import org.springframework.web.bind.annotation.ResponseStatus;
import org.springframework.web.bind.annotation.RestController;

/** Follow-ups can be logged and read, never changed or deleted. */
@RestController
@RequestMapping("/api/v1/organizations/{orgId}/follow-ups")
class FollowUpController {

	private final FollowUpService followUps;

	FollowUpController(FollowUpService followUps) {
		this.followUps = followUps;
	}

	@PostMapping
	@ResponseStatus(HttpStatus.CREATED)
	FollowUpView log(@PathVariable UUID orgId, @Valid @RequestBody LogRequest request) {
		return followUps.log(orgId, request.leadId(), request.clientId(), request.opportunityId(), request.kind(),
				request.summary(), request.happenedAt(), request.nextFollowUpOn());
	}

	@GetMapping("/{followUpId}")
	FollowUpView get(@PathVariable UUID orgId, @PathVariable UUID followUpId) {
		return followUps.get(orgId, followUpId);
	}

	record LogRequest(UUID leadId, UUID clientId, UUID opportunityId,
			@NotNull @Pattern(regexp = "CALL|EMAIL|MEETING|NOTE") String kind,
			@NotBlank @Size(max = 4000) String summary, OffsetDateTime happenedAt, LocalDate nextFollowUpOn) {
	}

}
