package com.projectbrain.delivery;

import static org.assertj.core.api.Assertions.assertThat;

import java.time.Duration;
import java.util.List;
import java.util.Map;
import java.util.UUID;

import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.condition.EnabledIfSystemProperty;

/** Real Docker. Run with -Dworker.docker.it=true; it pulls alpine:3.20 and uses a throwaway internal network. */
@EnabledIfSystemProperty(named = "worker.docker.it", matches = "true")
class LocalDockerRunnerIT {

	@Test
	void realDockerAcceptsEveryLimit() {
		ProcessCommandExecutor docker = new ProcessCommandExecutor();
		String network = "pb-worker-it-" + UUID.randomUUID().toString().substring(0, 8);
		docker.run(List.of("docker", "network", "create", "--internal", network), Map.of(), Duration.ofSeconds(30));
		try {
			WorkerProperties properties = new WorkerProperties(null, null, null, null, "alpine:3.20", network, null,
					null, null, null, null, null, null, null, null, null, null);
			LocalDockerRunner runner = new LocalDockerRunner(docker, properties);

			String handle = runner.start(new WorkerStart(UUID.randomUUID(), "pbw_it", "http://127.0.0.1:1",
					new WorkerLimits(60, 2.0, 2048L * 1024 * 1024, 1)));

			assertThat(handle).matches("[0-9a-f]{64}");
			runner.stop(handle);
		}
		finally {
			docker.run(List.of("docker", "network", "rm", network), Map.of(), Duration.ofSeconds(30));
		}
	}

}
