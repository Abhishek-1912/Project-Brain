package com.projectbrain.requirement;

import java.util.UUID;

import org.springframework.http.HttpStatus;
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
@RequestMapping("/api/v1/organizations/{orgId}")
class RequirementInventoryController {

	private final RequirementInventoryService inventory;

	private final AiRunService runs;

	RequirementInventoryController(RequirementInventoryService inventory, AiRunService runs) {
		this.inventory = inventory;
		this.runs = runs;
	}

	@PostMapping("/requirements/{documentId}/inventory/extract")
	@ResponseStatus(HttpStatus.ACCEPTED)
	AiRunService.RunAccepted extract(@PathVariable UUID orgId, @PathVariable UUID documentId,
			@RequestParam(defaultValue = "false") boolean fresh) {
		return runs.startRequirements(orgId, documentId, fresh);
	}

	@GetMapping("/requirements/{documentId}/inventory")
	RequirementInventoryService.InventoryView get(@PathVariable UUID orgId, @PathVariable UUID documentId) {
		return inventory.get(orgId, documentId);
	}

	@PatchMapping("/requirement-items/{itemId}")
	RequirementInventoryService.ItemView update(@PathVariable UUID orgId, @PathVariable UUID itemId,
			@RequestBody RequirementInventoryService.ItemUpdate update) {
		return inventory.update(orgId, itemId, update);
	}

	@PostMapping("/requirement-items/{itemId}/repair")
	RequirementInventoryService.ItemView repair(@PathVariable UUID orgId, @PathVariable UUID itemId,
			@RequestBody RequirementInventoryService.RepairRequest request) {
		return inventory.repair(orgId, itemId, request);
	}

}
