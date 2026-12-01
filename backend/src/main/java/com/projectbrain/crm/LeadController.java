package com.projectbrain.crm;

import java.util.List;
import java.util.UUID;

import com.projectbrain.crm.CrmViews.LeadDetail;
import com.projectbrain.crm.CrmViews.LeadView;
import com.projectbrain.crm.LeadStore.LeadFields;
import jakarta.validation.Valid;
import jakarta.validation.constraints.NotBlank;
import jakarta.validation.constraints.NotNull;
import jakarta.validation.constraints.Pattern;
import jakarta.validation.constraints.Size;
import org.springframework.http.HttpStatus;
import org.springframework.validation.annotation.Validated;
import org.springframework.web.bind.annotation.GetMapping;
import org.springframework.web.bind.annotation.PatchMapping;
import org.springframework.web.bind.annotation.PathVariable;
import org.springframework.web.bind.annotation.PostMapping;
import org.springframework.web.bind.annotation.RequestBody;
import org.springframework.web.bind.annotation.RequestMapping;
import org.springframework.web.bind.annotation.RequestParam;
import org.springframework.web.bind.annotation.ResponseStatus;
import org.springframework.web.bind.annotation.RestController;

@RestController
@Validated
@RequestMapping("/api/v1/organizations/{orgId}/leads")
class LeadController {

	static final String STATUSES = "NEW|CONTACTED|QUALIFIED|WON|LOST";

	private final LeadService leads;

	LeadController(LeadService leads) {
		this.leads = leads;
	}

	@GetMapping
	List<LeadView> list(@PathVariable UUID orgId,
			@RequestParam(required = false) @Pattern(regexp = STATUSES) String status) {
		return leads.list(orgId, status);
	}

	@PostMapping
	@ResponseStatus(HttpStatus.CREATED)
	LeadView create(@PathVariable UUID orgId, @Valid @RequestBody CreateRequest request) {
		return leads.create(orgId, request.fields());
	}

	@GetMapping("/{leadId}")
	LeadDetail get(@PathVariable UUID orgId, @PathVariable UUID leadId) {
		return leads.get(orgId, leadId);
	}

	@PatchMapping("/{leadId}")
	LeadView update(@PathVariable UUID orgId, @PathVariable UUID leadId, @Valid @RequestBody EditRequest request) {
		return leads.update(orgId, leadId, request.fields(), request.status(), request.lostReason(),
				request.version());
	}

	record CreateRequest(@NotBlank @Size(max = 200) String companyName, @Size(max = 200) String contactName,
			@Size(max = 320) String email, @Size(max = 40) String phone, @Size(max = 100) String source,
			UUID ownerUserId, @Size(max = 10000) String notes) {

		LeadFields fields() {
			return new LeadFields(companyName, contactName, email, phone, source, ownerUserId, notes);
		}

	}

	record EditRequest(@NotBlank @Size(max = 200) String companyName, @Size(max = 200) String contactName,
			@Size(max = 320) String email, @Size(max = 40) String phone, @Size(max = 100) String source,
			UUID ownerUserId, @Size(max = 10000) String notes, @NotNull @Pattern(regexp = STATUSES) String status,
			@Size(max = 500) String lostReason, @NotNull Long version) {

		LeadFields fields() {
			return new LeadFields(companyName, contactName, email, phone, source, ownerUserId, notes);
		}

	}

}
