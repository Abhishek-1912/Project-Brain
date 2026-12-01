package com.projectbrain.portal;

import java.util.List;
import java.util.UUID;

import com.projectbrain.portal.PortalViews.ScopeVersionView;
import com.projectbrain.portal.ScopeVersionService.ScopeVersionList;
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
import org.springframework.web.bind.annotation.ResponseStatus;
import org.springframework.web.bind.annotation.RestController;

@RestController
class ScopeVersionController {

	private static final String ORG = "/api/v1/organizations/{orgId}";

	private final ScopeVersionService scopes;

	ScopeVersionController(ScopeVersionService scopes) {
		this.scopes = scopes;
	}

	@GetMapping(ORG + "/projects/{projectId}/scope-versions")
	ScopeVersionList list(@PathVariable UUID orgId, @PathVariable UUID projectId) {
		return scopes.list(orgId, projectId);
	}

	@GetMapping(ORG + "/projects/{projectId}/scope-versions/stories")
	List<ScopeVersionService.StoryChoice> stories(@PathVariable UUID orgId, @PathVariable UUID projectId) {
		return scopes.stories(orgId, projectId);
	}

	@PostMapping(ORG + "/projects/{projectId}/scope-versions")
	@ResponseStatus(HttpStatus.CREATED)
	ScopeVersionView send(@PathVariable UUID orgId, @PathVariable UUID projectId,
			@Valid @RequestBody SendRequest request) {
		return scopes.send(orgId, projectId, request.summary(), request.storyIds());
	}

	@PostMapping(ORG + "/scope-versions/{versionId}/withdraw")
	ScopeVersionView withdraw(@PathVariable UUID orgId, @PathVariable UUID versionId) {
		return scopes.withdraw(orgId, versionId);
	}

	@PostMapping("/api/v1/portal/clients/{clientId}/scope-versions/{versionId}/decision")
	ScopeVersionView decide(@PathVariable UUID clientId, @PathVariable UUID versionId,
			@Valid @RequestBody DecisionRequest request) {
		return scopes.decide(clientId, versionId, "APPROVE".equals(request.decision()), request.number(),
				request.comment());
	}

	record SendRequest(@NotBlank @Size(max = 10000) String summary,
			@NotNull @Size(max = 200) List<@NotNull UUID> storyIds) {
	}

	record DecisionRequest(@NotNull @Pattern(regexp = "APPROVE|REQUEST_CHANGES") String decision,
			@NotNull Integer number, @Size(max = 4000) String comment) {
	}

}
