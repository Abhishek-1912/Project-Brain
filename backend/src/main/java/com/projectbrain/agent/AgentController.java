package com.projectbrain.agent;

import java.math.BigDecimal;
import java.util.List;
import java.util.UUID;

import com.projectbrain.agent.api.AgentVersion;
import com.projectbrain.task.api.TaskContract;
import jakarta.validation.Valid;
import jakarta.validation.constraints.DecimalMax;
import jakarta.validation.constraints.DecimalMin;
import jakarta.validation.constraints.Digits;
import jakarta.validation.constraints.Max;
import jakarta.validation.constraints.Min;
import jakarta.validation.constraints.NotBlank;
import jakarta.validation.constraints.NotNull;
import jakarta.validation.constraints.Pattern;
import jakarta.validation.constraints.Size;
import org.springframework.http.HttpStatus;
import org.springframework.web.bind.annotation.GetMapping;
import org.springframework.web.bind.annotation.PatchMapping;
import org.springframework.web.bind.annotation.PathVariable;
import org.springframework.web.bind.annotation.PostMapping;
import org.springframework.web.bind.annotation.RequestBody;
import org.springframework.web.bind.annotation.RequestMapping;
import org.springframework.web.bind.annotation.ResponseStatus;
import org.springframework.web.bind.annotation.RestController;

@RestController
@RequestMapping("/api/v1/organizations/{orgId}/agents")
class AgentController {

	private final AgentService agents;

	AgentController(AgentService agents) {
		this.agents = agents;
	}

	@GetMapping
	List<AgentView> list(@PathVariable UUID orgId) {
		return agents.list(orgId);
	}

	@PostMapping
	@ResponseStatus(HttpStatus.CREATED)
	AgentView create(@PathVariable UUID orgId, @Valid @RequestBody CreateAgent request) {
		return agents.create(orgId, request);
	}

	@GetMapping("/{agentId}/versions")
	List<AgentVersion> versions(@PathVariable UUID orgId, @PathVariable UUID agentId) {
		return agents.versions(orgId, agentId);
	}

	@PostMapping("/{agentId}/versions")
	@ResponseStatus(HttpStatus.CREATED)
	AgentVersion addVersion(@PathVariable UUID orgId, @PathVariable UUID agentId,
			@Valid @RequestBody AgentVersionInput request) {
		return agents.addVersion(orgId, agentId, request);
	}

	@PatchMapping("/{agentId}")
	AgentView update(@PathVariable UUID orgId, @PathVariable UUID agentId, @Valid @RequestBody AgentPatch request) {
		return agents.update(orgId, agentId, request);
	}

	record AgentView(UUID id, String key, String name, String description, UUID approverJobRoleId, boolean isStandard,
			boolean active, AgentVersion currentVersion) {
	}

	record CreateAgent(@NotNull String key, @NotBlank @Size(max = 80) String name, @Size(max = 500) String description,
			@NotNull UUID approverJobRoleId, @NotNull @Valid AgentVersionInput version) {
	}

	/** Unset limits use the defaults. */
	record AgentVersionInput(@NotBlank @Size(max = 20000) String rolePrompt, @Size(max = 50000) String playbook,
			@NotNull List<@NotNull String> allowedTools, @NotBlank String provider, @NotBlank String model,
			@Min(1000) @Max(500000) Integer maxTokensPerRun,
			@DecimalMin("0") @DecimalMax("10") @Digits(integer = 2, fraction = 4) BigDecimal maxCostUsdPerRun,
			@Min(1) @Max(50) Integer maxSteps,
			@NotNull @Pattern(regexp = TaskContract.OUTPUT_KIND_PATTERN) String outputKind,
			@Size(min = 1, max = 8) List<@NotNull @Pattern(regexp = TaskContract.OUTPUT_KIND_PATTERN) String> outputKinds) {
	}

	record AgentPatch(@Size(max = 80) @Pattern(regexp = "(?s).*\\S.*") String name,
			@Size(max = 500) String description, UUID approverJobRoleId, Boolean active) {
	}

}
