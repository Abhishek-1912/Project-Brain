package com.projectbrain.portal;

import java.util.List;
import java.util.UUID;

import com.projectbrain.portal.PortalAccessStore.ContactAccess;
import com.projectbrain.portal.PortalInviteService.CreatedInvite;
import com.projectbrain.portal.PortalInviteService.PortalClient;
import jakarta.validation.Valid;
import jakarta.validation.constraints.NotNull;
import org.springframework.http.HttpStatus;
import org.springframework.web.bind.annotation.DeleteMapping;
import org.springframework.web.bind.annotation.GetMapping;
import org.springframework.web.bind.annotation.PathVariable;
import org.springframework.web.bind.annotation.PostMapping;
import org.springframework.web.bind.annotation.RequestBody;
import org.springframework.web.bind.annotation.ResponseStatus;
import org.springframework.web.bind.annotation.RestController;

@RestController
class PortalInviteController {

	private static final String ORG = "/api/v1/organizations/{orgId}";

	private final PortalInviteService invites;

	PortalInviteController(PortalInviteService invites) {
		this.invites = invites;
	}

	@PostMapping(ORG + "/contacts/{contactId}/portal-invites")
	@ResponseStatus(HttpStatus.CREATED)
	CreatedInvite invite(@PathVariable UUID orgId, @PathVariable UUID contactId) {
		return invites.create(orgId, contactId);
	}

	@PostMapping(ORG + "/portal-invites/{inviteId}/cancel")
	@ResponseStatus(HttpStatus.NO_CONTENT)
	void cancel(@PathVariable UUID orgId, @PathVariable UUID inviteId) {
		invites.cancel(orgId, inviteId);
	}

	@DeleteMapping(ORG + "/contacts/{contactId}/portal-access")
	@ResponseStatus(HttpStatus.NO_CONTENT)
	void revoke(@PathVariable UUID orgId, @PathVariable UUID contactId) {
		invites.revoke(orgId, contactId);
	}

	@GetMapping(ORG + "/clients/{clientId}/portal-access")
	List<ContactAccess> access(@PathVariable UUID orgId, @PathVariable UUID clientId) {
		return invites.access(orgId, clientId);
	}

	@PostMapping("/api/v1/portal/invites/accept")
	AcceptedInvite accept(@Valid @RequestBody AcceptRequest request) {
		return new AcceptedInvite(invites.accept(request.token()));
	}

	@GetMapping("/api/v1/portal/clients")
	List<PortalClient> myClients() {
		return invites.myClients();
	}

	record AcceptRequest(@NotNull String token) {
	}

	record AcceptedInvite(UUID clientId) {
	}

}
