package com.projectbrain.portal;

import java.util.List;
import java.util.UUID;

import com.projectbrain.portal.PortalViews.ReleaseAcceptanceView;
import com.projectbrain.portal.ReleaseAcceptanceService.ClientDecision;
import jakarta.validation.Valid;
import jakarta.validation.constraints.NotNull;
import jakarta.validation.constraints.Pattern;
import jakarta.validation.constraints.Size;
import org.springframework.http.HttpStatus;
import org.springframework.http.ResponseEntity;
import org.springframework.web.bind.annotation.GetMapping;
import org.springframework.web.bind.annotation.PathVariable;
import org.springframework.web.bind.annotation.PostMapping;
import org.springframework.web.bind.annotation.RequestBody;
import org.springframework.web.bind.annotation.ResponseStatus;
import org.springframework.web.bind.annotation.RestController;

@RestController
class ReleaseAcceptanceController {

	private static final String ORG = "/api/v1/organizations/{orgId}";

	private final ReleaseAcceptanceService acceptances;

	ReleaseAcceptanceController(ReleaseAcceptanceService acceptances) {
		this.acceptances = acceptances;
	}

	@GetMapping(ORG + "/releases/{releaseId}/client-acceptance")
	ResponseEntity<ReleaseAcceptanceView> get(@PathVariable UUID orgId, @PathVariable UUID releaseId) {
		return acceptances.get(orgId, releaseId)
			.map(ResponseEntity::ok)
			.orElseGet(() -> ResponseEntity.noContent().build());
	}

	@PostMapping(ORG + "/releases/{releaseId}/client-acceptance")
	@ResponseStatus(HttpStatus.CREATED)
	ReleaseAcceptanceView send(@PathVariable UUID orgId, @PathVariable UUID releaseId) {
		return acceptances.send(orgId, releaseId);
	}

	@GetMapping(ORG + "/client-decisions")
	List<ClientDecision> recentProblems(@PathVariable UUID orgId) {
		return acceptances.recentProblems(orgId);
	}

	@PostMapping("/api/v1/portal/clients/{clientId}/release-acceptances/{acceptanceId}/decision")
	ReleaseAcceptanceView decide(@PathVariable UUID clientId, @PathVariable UUID acceptanceId,
			@Valid @RequestBody DecisionRequest request) {
		return acceptances.decide(clientId, acceptanceId, "ACCEPT".equals(request.decision()), request.comment());
	}

	record DecisionRequest(@NotNull @Pattern(regexp = "ACCEPT|REPORT_PROBLEM") String decision,
			@Size(max = 4000) String comment) {
	}

}
