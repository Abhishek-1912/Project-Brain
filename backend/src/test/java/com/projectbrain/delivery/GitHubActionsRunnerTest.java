package com.projectbrain.delivery;

import static org.assertj.core.api.Assertions.assertThat;

import java.time.Duration;
import java.util.UUID;

import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.Test;
import tools.jackson.databind.JsonNode;
import tools.jackson.databind.json.JsonMapper;

class GitHubActionsRunnerTest {

	private final JsonMapper json = JsonMapper.builder().build();

	private final FakeGitHub github = new FakeGitHub();

	private final GitHubProperties properties = new GitHubProperties(github.url(), "12345",
			com.projectbrain.support.GitHubTestSupport.PRIVATE_KEY, "app", Duration.ofSeconds(120));

	private final GitHubActionsRunner runner = new GitHubActionsRunner(new GitHubAppTokens(properties, json),
			new HttpGitHubClient(properties, json), WorkerTestProperties.defaults());

	private final UUID run = UUID.randomUUID();

	@AfterEach
	void close() {
		github.close();
	}

	@Test
	void dispatchesTheWorkerWorkflowWithOnlyTheRunAndTicket() throws Exception {
		github.on("POST", "/app/installations/9/access_tokens", 201,
				"{\"token\":\"ghs_actions\",\"expires_at\":\"2999-01-01T00:00:00Z\"}")
			.on("POST", "/repos/acme/workers/actions/workflows/worker.yml/dispatches", 204, "");

		String handle = runner.start(new WorkerStart(run, "pbw_ticket", "https://brain.example", new WorkerLimits(1200,
				2.0, 1, 1)));

		assertThat(handle).isEqualTo("actions:" + run);
		JsonNode token = json.readTree(github.requests("POST", "/app/installations/9/access_tokens").get(0).body());
		assertThat(token.get("repositories").get(0).asString()).isEqualTo("workers");
		assertThat(token.get("permissions").get("actions").asString()).isEqualTo("write");
		JsonNode dispatch = json.readTree(
				github.requests("POST", "/repos/acme/workers/actions/workflows/worker.yml/dispatches").get(0).body());
		assertThat(dispatch.get("ref").asString()).isEqualTo("main");
		assertThat(dispatch.get("inputs").size()).isEqualTo(2);
		assertThat(dispatch.get("inputs").get("run_id").asString()).isEqualTo(run.toString());
		assertThat(dispatch.get("inputs").get("ticket").asString()).isEqualTo("pbw_ticket");
	}

	@Test
	void stopCancelsTheMatchingWorkflowRun() {
		github.on("POST", "/app/installations/9/access_tokens", 201,
				"{\"token\":\"ghs_actions\",\"expires_at\":\"2999-01-01T00:00:00Z\"}")
			.on("GET", "/repos/acme/workers/actions/workflows/worker.yml/runs?event=workflow_dispatch&per_page=50", 200,
					"{\"workflow_runs\":[{\"id\":5,\"display_title\":\"worker other\",\"status\":\"in_progress\"},"
							+ "{\"id\":6,\"display_title\":\"worker " + run + "\",\"status\":\"in_progress\"}]}")
			.on("POST", "/repos/acme/workers/actions/runs/6/cancel", 202, "{}");

		assertThat(runner.isAlive("actions:" + run)).isTrue();
		runner.stop("actions:" + run);

		assertThat(github.requests("POST", "/repos/acme/workers/actions/runs/6/cancel")).hasSize(1);
		assertThat(github.requests("POST", "/repos/acme/workers/actions/runs/5/cancel")).isEmpty();
	}

}
