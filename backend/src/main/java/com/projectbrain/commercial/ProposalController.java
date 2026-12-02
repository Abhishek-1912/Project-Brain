package com.projectbrain.commercial;

import java.time.LocalDate;
import java.util.List;
import java.util.UUID;

import com.projectbrain.commercial.ProposalService.ProposalView;
import com.projectbrain.commercial.ProposalStore.Fields;
import com.projectbrain.commercial.ProposalStore.Phase;
import jakarta.validation.Valid;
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
@RequestMapping("/api/v1/organizations/{orgId}/proposals")
class ProposalController {

	private final ProposalService proposals;

	ProposalController(ProposalService proposals) {
		this.proposals = proposals;
	}

	@GetMapping
	List<ProposalView> list(@PathVariable UUID orgId, @RequestParam UUID opportunityId) {
		return proposals.list(orgId, opportunityId);
	}

	@PostMapping
	@ResponseStatus(HttpStatus.CREATED)
	ProposalView create(@PathVariable UUID orgId, @Valid @RequestBody CreateRequest request) {
		return proposals.create(orgId, request.opportunityId(), request.fields());
	}

	@GetMapping("/{id}")
	ProposalView get(@PathVariable UUID orgId, @PathVariable UUID id) {
		return proposals.get(orgId, id);
	}

	@PutMapping("/{id}")
	ProposalView update(@PathVariable UUID orgId, @PathVariable UUID id, @Valid @RequestBody EditRequest request) {
		return proposals.update(orgId, id, request.fields(), request.version());
	}

	@DeleteMapping("/{id}")
	@ResponseStatus(HttpStatus.NO_CONTENT)
	void delete(@PathVariable UUID orgId, @PathVariable UUID id) {
		proposals.delete(orgId, id);
	}

	@PostMapping("/{id}/send")
	ProposalView send(@PathVariable UUID orgId, @PathVariable UUID id) {
		return proposals.send(orgId, id);
	}

	@PostMapping("/{id}/revise")
	@ResponseStatus(HttpStatus.CREATED)
	ProposalView revise(@PathVariable UUID orgId, @PathVariable UUID id) {
		return proposals.revise(orgId, id);
	}

	@PostMapping("/{id}/withdraw")
	ProposalView withdraw(@PathVariable UUID orgId, @PathVariable UUID id) {
		return proposals.withdraw(orgId, id);
	}

	@PostMapping("/{id}/record-outcome")
	ProposalView recordOutcome(@PathVariable UUID orgId, @PathVariable UUID id,
			@Valid @RequestBody QuotationController.OutcomeRequest request) {
		return proposals.recordOutcome(orgId, id, request.outcome());
	}

	record PhaseRequest(@NotBlank @Size(max = 200) String name, LocalDate startsOn, LocalDate endsOn,
			@Size(max = 1000) String note) {

		Phase phase() {
			return new Phase(name.strip(), startsOn, endsOn, CommercialViews.clean(note));
		}

	}

	record CreateRequest(@NotNull UUID opportunityId, UUID quotationId, @NotBlank @Size(max = 200) String title,
			@Size(max = 10000) String scopeSummary,
			@Size(max = 50) List<@NotBlank @Size(max = 300) String> deliverables,
			@Size(max = 30) List<@Valid @NotNull PhaseRequest> timeline, @Size(max = 20000) String technicalApproach) {

		Fields fields() {
			return ProposalController.fields(quotationId, title, scopeSummary, deliverables, timeline,
					technicalApproach);
		}

	}

	record EditRequest(UUID quotationId, @NotBlank @Size(max = 200) String title,
			@Size(max = 10000) String scopeSummary,
			@Size(max = 50) List<@NotBlank @Size(max = 300) String> deliverables,
			@Size(max = 30) List<@Valid @NotNull PhaseRequest> timeline, @Size(max = 20000) String technicalApproach,
			@NotNull Long version) {

		Fields fields() {
			return ProposalController.fields(quotationId, title, scopeSummary, deliverables, timeline,
					technicalApproach);
		}

	}

	private static Fields fields(UUID quotationId, String title, String scopeSummary, List<String> deliverables,
			List<PhaseRequest> timeline, String technicalApproach) {
		return new Fields(quotationId, title.strip(), CommercialViews.clean(scopeSummary),
				deliverables == null ? List.of() : deliverables.stream().map(String::strip).toList(),
				timeline == null ? List.of() : timeline.stream().map(PhaseRequest::phase).toList(),
				CommercialViews.clean(technicalApproach));
	}

}
