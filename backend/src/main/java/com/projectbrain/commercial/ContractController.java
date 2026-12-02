package com.projectbrain.commercial;

import java.math.BigDecimal;
import java.time.LocalDate;
import java.util.List;
import java.util.UUID;

import com.fasterxml.jackson.annotation.JsonUnwrapped;
import com.projectbrain.commercial.ContractService.SentContract;
import com.projectbrain.commercial.ContractStore.Fields;
import com.projectbrain.commercial.ContractStore.MilestoneInput;
import jakarta.validation.Valid;
import jakarta.validation.constraints.DecimalMin;
import jakarta.validation.constraints.Digits;
import jakarta.validation.constraints.NotBlank;
import jakarta.validation.constraints.NotNull;
import jakarta.validation.constraints.Pattern;
import jakarta.validation.constraints.Size;
import org.springframework.http.HttpStatus;
import org.springframework.web.bind.annotation.DeleteMapping;
import org.springframework.web.bind.annotation.GetMapping;
import org.springframework.web.bind.annotation.PathVariable;
import org.springframework.web.bind.annotation.PostMapping;
import org.springframework.web.bind.annotation.PutMapping;
import org.springframework.web.bind.annotation.RequestBody;
import org.springframework.web.bind.annotation.RequestMapping;
import org.springframework.web.bind.annotation.RequestParam;
import org.springframework.web.bind.annotation.ResponseStatus;
import org.springframework.web.bind.annotation.RestController;

@RestController
@RequestMapping("/api/v1/organizations/{orgId}/contracts")
class ContractController {

	private final ContractService contracts;

	ContractController(ContractService contracts) {
		this.contracts = contracts;
	}

	@GetMapping
	List<ContractView> list(@PathVariable UUID orgId, @RequestParam(required = false) UUID projectId,
			@RequestParam(required = false) UUID clientId) {
		return contracts.list(orgId, projectId, clientId);
	}

	@PostMapping
	@ResponseStatus(HttpStatus.CREATED)
	ContractView create(@PathVariable UUID orgId, @Valid @RequestBody CreateRequest request) {
		return contracts.create(orgId, request.projectId(), request.fields());
	}

	@GetMapping("/{id}")
	ContractView get(@PathVariable UUID orgId, @PathVariable UUID id) {
		return contracts.get(orgId, id);
	}

	@PutMapping("/{id}")
	ContractView update(@PathVariable UUID orgId, @PathVariable UUID id, @Valid @RequestBody EditRequest request) {
		return contracts.update(orgId, id, request.fields(), request.version());
	}

	@DeleteMapping("/{id}")
	@ResponseStatus(HttpStatus.NO_CONTENT)
	void delete(@PathVariable UUID orgId, @PathVariable UUID id) {
		contracts.delete(orgId, id);
	}

	@PostMapping("/{id}/send")
	SentView send(@PathVariable UUID orgId, @PathVariable UUID id) {
		SentContract sent = contracts.send(orgId, id);
		return new SentView(sent.contract(), sent.hasPortalAccess());
	}

	@PostMapping("/{id}/withdraw")
	ContractView withdraw(@PathVariable UUID orgId, @PathVariable UUID id) {
		return contracts.withdraw(orgId, id);
	}

	/** The sent contract, plus whether any client contact can see it in the portal yet. */
	record SentView(@JsonUnwrapped ContractView contract, boolean hasPortalAccess) {
	}

	record MilestoneRequest(@NotBlank @Size(max = 200) String title,
			@NotNull @DecimalMin(value = "0", inclusive = false) @Digits(integer = 12, fraction = 2) BigDecimal amount,
			LocalDate dueOn, @Size(max = 200) String dueNote) {

		MilestoneInput input() {
			return new MilestoneInput(title.strip(), amount, dueOn, CommercialViews.clean(dueNote));
		}

	}

	record CreateRequest(@NotNull UUID projectId, @NotNull UUID scopeVersionId, UUID proposalId,
			@NotBlank @Size(max = 200) String title, LocalDate startsOn,
			@NotNull @Pattern(regexp = "[A-Z]{3}") String currency, @Size(max = 20000) String ownershipTerms,
			@Size(max = 20000) String confidentialityTerms, @Size(max = 20000) String paymentTerms,
			@NotNull @Size(max = 50) List<@Valid @NotNull MilestoneRequest> milestones) {

		Fields fields() {
			return ContractController.fields(scopeVersionId, proposalId, title, startsOn, currency, ownershipTerms,
					confidentialityTerms, paymentTerms, milestones);
		}

	}

	record EditRequest(@NotNull UUID scopeVersionId, UUID proposalId, @NotBlank @Size(max = 200) String title,
			LocalDate startsOn, @NotNull @Pattern(regexp = "[A-Z]{3}") String currency,
			@Size(max = 20000) String ownershipTerms, @Size(max = 20000) String confidentialityTerms,
			@Size(max = 20000) String paymentTerms,
			@NotNull @Size(max = 50) List<@Valid @NotNull MilestoneRequest> milestones, @NotNull Long version) {

		Fields fields() {
			return ContractController.fields(scopeVersionId, proposalId, title, startsOn, currency, ownershipTerms,
					confidentialityTerms, paymentTerms, milestones);
		}

	}

	private static Fields fields(UUID scopeVersionId, UUID proposalId, String title, LocalDate startsOn,
			String currency, String ownershipTerms, String confidentialityTerms, String paymentTerms,
			List<MilestoneRequest> milestones) {
		return new Fields(scopeVersionId, proposalId, title.strip(), startsOn, currency,
				CommercialViews.clean(ownershipTerms), CommercialViews.clean(confidentialityTerms),
				CommercialViews.clean(paymentTerms), milestones.stream().map(MilestoneRequest::input).toList());
	}

}
