package com.projectbrain.crm;

import java.util.List;
import java.util.UUID;

import com.projectbrain.crm.ClientService.ClientDetail;
import com.projectbrain.crm.ClientStore.ClientSummary;
import com.projectbrain.crm.ClientStore.ClientView;
import com.projectbrain.crm.ClientStore.ContactFields;
import com.projectbrain.crm.ClientStore.ContactView;
import com.projectbrain.crm.api.ClientDirectory.ClientRef;
import jakarta.validation.Valid;
import jakarta.validation.constraints.NotBlank;
import jakarta.validation.constraints.NotNull;
import jakarta.validation.constraints.Pattern;
import jakarta.validation.constraints.Size;
import org.springframework.http.HttpStatus;
import org.springframework.http.ResponseEntity;
import org.springframework.web.bind.annotation.DeleteMapping;
import org.springframework.web.bind.annotation.GetMapping;
import org.springframework.web.bind.annotation.PatchMapping;
import org.springframework.web.bind.annotation.PathVariable;
import org.springframework.web.bind.annotation.PostMapping;
import org.springframework.web.bind.annotation.RequestBody;
import org.springframework.web.bind.annotation.RequestMapping;
import org.springframework.web.bind.annotation.ResponseStatus;
import org.springframework.web.bind.annotation.RestController;

@RestController
@RequestMapping("/api/v1/organizations/{orgId}")
class ClientController {

	private final ClientService clients;

	private final ConvertLeadService converter;

	ClientController(ClientService clients, ConvertLeadService converter) {
		this.clients = clients;
		this.converter = converter;
	}

	@GetMapping("/clients")
	List<ClientSummary> list(@PathVariable UUID orgId) {
		return clients.list(orgId);
	}

	@PostMapping("/clients")
	@ResponseStatus(HttpStatus.CREATED)
	ClientView create(@PathVariable UUID orgId, @Valid @RequestBody CreateRequest request) {
		return clients.create(orgId, request.name(), request.notes());
	}

	@GetMapping("/clients/{clientId}")
	ClientDetail get(@PathVariable UUID orgId, @PathVariable UUID clientId) {
		return clients.get(orgId, clientId);
	}

	@PatchMapping("/clients/{clientId}")
	ClientView update(@PathVariable UUID orgId, @PathVariable UUID clientId, @Valid @RequestBody EditRequest request) {
		return clients.update(orgId, clientId, request.name(), request.notes(), request.status(),
				request.billingAddress(), request.taxId(), request.version());
	}

	@PostMapping("/clients/{clientId}/contacts")
	@ResponseStatus(HttpStatus.CREATED)
	ContactView addContact(@PathVariable UUID orgId, @PathVariable UUID clientId,
			@Valid @RequestBody ContactRequest request) {
		return clients.addContact(orgId, clientId, request.fields());
	}

	@PatchMapping("/contacts/{contactId}")
	ContactView updateContact(@PathVariable UUID orgId, @PathVariable UUID contactId,
			@Valid @RequestBody ContactEditRequest request) {
		return clients.updateContact(orgId, contactId,
				new ContactFields(request.name(), request.email(), request.phone(), request.jobTitle()),
				request.version());
	}

	@DeleteMapping("/contacts/{contactId}")
	@ResponseStatus(HttpStatus.NO_CONTENT)
	void deleteContact(@PathVariable UUID orgId, @PathVariable UUID contactId) {
		clients.deleteContact(orgId, contactId);
	}

	@PostMapping("/clients/{clientId}/projects")
	@ResponseStatus(HttpStatus.NO_CONTENT)
	void link(@PathVariable UUID orgId, @PathVariable UUID clientId, @Valid @RequestBody LinkRequest request) {
		clients.link(orgId, clientId, request.projectId());
	}

	@DeleteMapping("/clients/{clientId}/projects/{projectId}")
	@ResponseStatus(HttpStatus.NO_CONTENT)
	void unlink(@PathVariable UUID orgId, @PathVariable UUID clientId, @PathVariable UUID projectId) {
		clients.unlink(orgId, clientId, projectId);
	}

	@GetMapping("/projects/{projectId}/client")
	ResponseEntity<ProjectClient> projectClient(@PathVariable UUID orgId, @PathVariable UUID projectId) {
		return clients.clientOfProject(orgId, projectId)
			.map(ClientController::view)
			.map(ResponseEntity::ok)
			.orElseGet(() -> ResponseEntity.noContent().build());
	}

	@PostMapping("/leads/{leadId}/convert")
	ClientView convert(@PathVariable UUID orgId, @PathVariable UUID leadId, @Valid @RequestBody ConvertRequest request) {
		return converter.convert(orgId, leadId, request.clientName(), request.existingClientId());
	}

	record ProjectClient(UUID id, String name) {
	}

	record CreateRequest(@NotBlank @Size(max = 200) String name, @Size(max = 10000) String notes) {
	}

	record EditRequest(@NotBlank @Size(max = 200) String name, @Size(max = 10000) String notes,
			@NotNull @Pattern(regexp = "ACTIVE|ARCHIVED") String status, @Size(max = 1000) String billingAddress,
			@Size(max = 50) String taxId, @NotNull Long version) {
	}

	record ContactRequest(@NotBlank @Size(max = 200) String name, @Size(max = 320) String email,
			@Size(max = 40) String phone, @Size(max = 100) String jobTitle) {

		ContactFields fields() {
			return new ContactFields(name, email, phone, jobTitle);
		}

	}

	record ContactEditRequest(@NotBlank @Size(max = 200) String name, @Size(max = 320) String email,
			@Size(max = 40) String phone, @Size(max = 100) String jobTitle, @NotNull Long version) {
	}

	record LinkRequest(@NotNull UUID projectId) {
	}

	record ConvertRequest(@Size(max = 200) String clientName, UUID existingClientId) {
	}

	private static ProjectClient view(ClientRef ref) {
		return new ProjectClient(ref.id(), ref.name());
	}

}
