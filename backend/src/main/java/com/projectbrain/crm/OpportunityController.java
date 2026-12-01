package com.projectbrain.crm;

import java.math.BigDecimal;
import java.time.LocalDate;
import java.util.UUID;

import com.projectbrain.crm.CrmStore.OpportunityFields;
import com.projectbrain.crm.CrmViews.OpportunityView;
import jakarta.validation.Valid;
import jakarta.validation.constraints.DecimalMin;
import jakarta.validation.constraints.Digits;
import jakarta.validation.constraints.NotBlank;
import jakarta.validation.constraints.NotNull;
import jakarta.validation.constraints.Pattern;
import jakarta.validation.constraints.Size;
import org.springframework.http.HttpStatus;
import org.springframework.web.bind.annotation.PatchMapping;
import org.springframework.web.bind.annotation.PathVariable;
import org.springframework.web.bind.annotation.PostMapping;
import org.springframework.web.bind.annotation.RequestBody;
import org.springframework.web.bind.annotation.RequestMapping;
import org.springframework.web.bind.annotation.ResponseStatus;
import org.springframework.web.bind.annotation.RestController;

@RestController
@RequestMapping("/api/v1/organizations/{orgId}/opportunities")
class OpportunityController {

	private static final String STAGES = "OPEN|WON|LOST";

	private static final String CURRENCY = "[A-Z]{3}";

	private final OpportunityService opportunities;

	OpportunityController(OpportunityService opportunities) {
		this.opportunities = opportunities;
	}

	@PostMapping
	@ResponseStatus(HttpStatus.CREATED)
	OpportunityView create(@PathVariable UUID orgId, @Valid @RequestBody CreateRequest request) {
		return opportunities.create(orgId, request.leadId(), request.clientId(),
				new OpportunityFields(request.title(), request.estimatedValue(), request.currency(), request.stage(),
						request.expectedCloseDate(), request.projectId()));
	}

	@PatchMapping("/{opportunityId}")
	OpportunityView update(@PathVariable UUID orgId, @PathVariable UUID opportunityId,
			@Valid @RequestBody EditRequest request) {
		return opportunities.update(orgId, opportunityId,
				new OpportunityFields(request.title(), request.estimatedValue(), request.currency(), request.stage(),
						request.expectedCloseDate(), request.projectId()),
				request.version());
	}

	record CreateRequest(UUID leadId, UUID clientId, @NotBlank @Size(max = 200) String title,
			@DecimalMin("0") @Digits(integer = 12, fraction = 2) BigDecimal estimatedValue,
			@Pattern(regexp = CURRENCY) String currency, @Pattern(regexp = STAGES) String stage,
			LocalDate expectedCloseDate, UUID projectId) {
	}

	record EditRequest(@NotBlank @Size(max = 200) String title,
			@DecimalMin("0") @Digits(integer = 12, fraction = 2) BigDecimal estimatedValue,
			@NotNull @Pattern(regexp = CURRENCY) String currency, @NotNull @Pattern(regexp = STAGES) String stage,
			LocalDate expectedCloseDate, UUID projectId, @NotNull Long version) {
	}

}
