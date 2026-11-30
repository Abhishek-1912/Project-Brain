package com.projectbrain.delivery;

import com.projectbrain.delivery.api.WorkerControl;
import org.springframework.context.annotation.Bean;
import org.springframework.context.annotation.Configuration;
import org.springframework.scheduling.annotation.EnableScheduling;

@Configuration
@EnableScheduling
class WorkerConfiguration {

	/** The runner named by WORKER_RUNNER: docker (the default) or github-actions. */
	@Bean
	WorkerRunner workerRunner(WorkerProperties properties, GitHubAppTokens tokens, GitHubClient github) {
		return switch (properties.runner()) {
			case "github-actions" -> new GitHubActionsRunner(tokens, github, properties);
			case "docker" -> new LocalDockerRunner(new ProcessCommandExecutor(), properties);
			default -> throw new IllegalStateException("WORKER_RUNNER must be docker or github-actions.");
		};
	}

	@Bean
	WorkerControl workerControl(WorkerRunner runner) {
		return handle -> {
			if (handle != null) {
				runner.stop(handle);
			}
		};
	}

}
