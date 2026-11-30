package com.projectbrain.delivery;

import java.time.Instant;
import java.util.List;
import java.util.UUID;

import com.projectbrain.agent.api.CodingRunSupport.ModelRelay;
import com.projectbrain.identity.api.AccessTokenAuthentication;
import com.projectbrain.identity.api.AccessTokenResolver.ResolvedToken;
import com.projectbrain.task.api.ContractInputs;
import jakarta.validation.Valid;
import jakarta.validation.constraints.Max;
import jakarta.validation.constraints.Min;
import jakarta.validation.constraints.NotBlank;
import jakarta.validation.constraints.NotNull;
import jakarta.validation.constraints.Pattern;
import jakarta.validation.constraints.Size;
import org.springframework.http.HttpStatus;
import org.springframework.http.ProblemDetail;
import org.springframework.http.ResponseEntity;
import org.springframework.security.core.Authentication;
import org.springframework.web.bind.annotation.ExceptionHandler;
import org.springframework.web.bind.annotation.PathVariable;
import org.springframework.web.bind.annotation.PostMapping;
import org.springframework.web.bind.annotation.RequestBody;
import org.springframework.web.bind.annotation.RequestMapping;
import org.springframework.web.bind.annotation.ResponseStatus;
import org.springframework.web.bind.annotation.RestController;
import tools.jackson.databind.JsonNode;

/** Routes for coding workers. Claim takes a one-time ticket; the rest take the run's own token. */
@RestController
@RequestMapping("/api/v1/worker")
class WorkerController {

	private final WorkerRunService workers;

	WorkerController(WorkerRunService workers) {
		this.workers = workers;
	}

	@PostMapping("/claim")
	ClaimResponse claim(@Valid @RequestBody ClaimRequest request) {
		return workers.claim(request.runId(), request.ticket());
	}

	@PostMapping("/runs/{runId}/steps")
	@ResponseStatus(HttpStatus.NO_CONTENT)
	void step(@PathVariable UUID runId, @Valid @RequestBody StepRequest request, Authentication authentication) {
		workers.step(token(authentication), runId, request);
	}

	@PostMapping("/runs/{runId}/model")
	ResponseEntity<Object> model(@PathVariable UUID runId, @RequestBody JsonNode call, Authentication authentication) {
		ModelRelay relay = workers.model(token(authentication), runId, call);
		return switch (relay.outcome()) {
			case OK -> ResponseEntity.ok(relay.reply());
			case REFUSED -> ResponseEntity.status(HttpStatus.CONFLICT).body(java.util.Map.of("code", relay.code()));
			default -> ResponseEntity.status(HttpStatus.BAD_GATEWAY).body(java.util.Map.of("code", relay.code()));
		};
	}

	@PostMapping("/runs/{runId}/heartbeat")
	@ResponseStatus(HttpStatus.NO_CONTENT)
	void heartbeat(@PathVariable UUID runId, Authentication authentication) {
		workers.heartbeat(token(authentication), runId);
	}

	@ExceptionHandler(WorkerAccessDenied.class)
	ResponseEntity<ProblemDetail> denied(WorkerAccessDenied ex) {
		return ResponseEntity.status(HttpStatus.UNAUTHORIZED)
			.body(ProblemDetail.forStatusAndDetail(HttpStatus.UNAUTHORIZED, ex.getMessage()));
	}

	static ResolvedToken token(Authentication authentication) {
		return authentication instanceof AccessTokenAuthentication access ? access.token() : null;
	}

	record ClaimRequest(@NotNull UUID runId, @NotBlank @Size(max = 200) String ticket) {
	}

	record ClaimResponse(String runToken, String githubToken, Instant githubTokenExpiresAt, RepoView repo,
			String branch, ContractView contract, String rolePrompt, String playbook, List<String> rejectionComments,
			Caps caps, long tokenCap, List<String> allowedTools, String provider, String model) {

		@Override
		public String toString() {
			return "ClaimResponse[branch=" + branch + "]";
		}

	}

	record RepoView(String owner, String name, String cloneUrl) {
	}

	record ContractView(String goal, List<String> acceptanceCriteria, ContractInputs inputs) {
	}

	record Caps(int timeSeconds, int maxSteps, int commandSeconds) {
	}

	record StepRequest(@Min(1) @Max(1000) int step,
			@NotNull @Pattern(regexp = "MODEL|TOOL|FILE_WRITE|FILE_DELETE|COMMAND|COMMIT|CHECK") String kind,
			@Size(max = 100) String toolName, @NotBlank @Size(max = 300) String summary,
			@Size(max = 500) @Pattern(regexp = "https://github\\.com/.*") String link, @Min(0) int inputTokens,
			@Min(0) int outputTokens, @Min(0) int durationMs, @NotNull @Pattern(regexp = "OK|ERROR|DENIED") String outcome) {
	}

}
