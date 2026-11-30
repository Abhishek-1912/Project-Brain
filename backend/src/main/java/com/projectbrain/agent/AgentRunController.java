package com.projectbrain.agent;

import java.util.List;
import java.util.UUID;

import com.projectbrain.agent.AgentRunStore.RunView;
import com.projectbrain.agent.ContractDraftService.Suggestion;
import jakarta.validation.Valid;
import jakarta.validation.constraints.NotNull;
import org.springframework.http.HttpStatus;
import org.springframework.web.bind.annotation.GetMapping;
import org.springframework.web.bind.annotation.PathVariable;
import org.springframework.web.bind.annotation.PostMapping;
import org.springframework.web.bind.annotation.RequestBody;
import org.springframework.web.bind.annotation.RequestMapping;
import org.springframework.web.bind.annotation.ResponseStatus;
import org.springframework.web.bind.annotation.RestController;

@RestController
@RequestMapping("/api/v1/organizations/{orgId}")
class AgentRunController {

	private final AgentRunService runs;

	private final ContractDraftService drafts;

	AgentRunController(AgentRunService runs, ContractDraftService drafts) {
		this.runs = runs;
		this.drafts = drafts;
	}

	@PostMapping("/tasks/{taskId}/agent-runs")
	@ResponseStatus(HttpStatus.ACCEPTED)
	RunView start(@PathVariable UUID orgId, @PathVariable UUID taskId, @Valid @RequestBody StartRequest request) {
		return runs.start(orgId, taskId, request.agentId());
	}

	@PostMapping("/tasks/{taskId}/test-rounds/current/qa-run")
	@ResponseStatus(HttpStatus.ACCEPTED)
	RunView startQa(@PathVariable UUID orgId, @PathVariable UUID taskId) {
		return runs.startQa(orgId, taskId);
	}

	@GetMapping("/tasks/{taskId}/agent-runs")
	List<RunView> forTask(@PathVariable UUID orgId, @PathVariable UUID taskId) {
		return runs.forTask(orgId, taskId);
	}

	@GetMapping("/agent-runs/{runId}")
	RunView get(@PathVariable UUID orgId, @PathVariable UUID runId) {
		return runs.get(orgId, runId);
	}

	@PostMapping("/agent-runs/{runId}/stop")
	@ResponseStatus(HttpStatus.NO_CONTENT)
	void stop(@PathVariable UUID orgId, @PathVariable UUID runId) {
		runs.stop(orgId, runId);
	}

	@PostMapping("/tasks/{taskId}/contract/draft")
	Suggestion draftContract(@PathVariable UUID orgId, @PathVariable UUID taskId) {
		return drafts.draft(orgId, taskId);
	}

	record StartRequest(@NotNull UUID agentId) {
	}

}
