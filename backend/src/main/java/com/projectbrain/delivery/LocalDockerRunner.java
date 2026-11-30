package com.projectbrain.delivery;

import java.time.Duration;
import java.util.ArrayList;
import java.util.HashMap;
import java.util.List;
import java.util.Map;
import java.util.regex.Pattern;

import com.projectbrain.delivery.CommandExecutor.CommandResult;

/**
 * Runs each worker as a locked-down container on this machine: limited CPU, memory and processes, a read-only file
 * system apart from its work folder, no host folders, no Docker socket, no added privileges, and a network that only
 * reaches the allowlist proxy.
 */
class LocalDockerRunner implements WorkerRunner {

	private static final Pattern CONTAINER_ID = Pattern.compile("[0-9a-f]{12,64}");

	private static final Duration DOCKER_TIMEOUT = Duration.ofSeconds(60);

	private final CommandExecutor docker;

	private final WorkerProperties properties;

	LocalDockerRunner(CommandExecutor docker, WorkerProperties properties) {
		this.docker = docker;
		this.properties = properties;
	}

	@Override
	public String start(WorkerStart start) {
		if (docker.run(List.of("docker", "network", "inspect", properties.network()), Map.of(), DOCKER_TIMEOUT)
			.exitCode() != 0) {
			throw new WorkerStartException("the Docker network " + properties.network() + " does not exist");
		}
		long memoryMb = start.limits().memoryBytes() / (1024 * 1024);
		List<String> argv = new ArrayList<>(List.of("docker", "run", "-d", "--rm", "--label",
				"projectbrain.run=" + start.runId(), "--cpus", String.valueOf(start.limits().cpus()), "--memory",
				memoryMb + "m", "--memory-swap", memoryMb + "m", "--pids-limit", "512", "--read-only", "--tmpfs",
				"/tmp:rw,size=256m", "--mount", "type=volume,dst=/work", "--user", "10001", "--network",
				properties.network(), "--security-opt", "no-new-privileges", "--cap-drop", "ALL"));
		// Values travel in the docker process's environment, so the ticket never appears in the process list.
		Map<String, String> env = new HashMap<>();
		env.put("PB_RUN_ID", start.runId().toString());
		env.put("PB_TICKET", start.ticket());
		env.put("PB_BACKEND_URL", start.backendUrl());
		env.put("PB_TIME_SECONDS", String.valueOf(start.limits().timeSeconds()));
		if (properties.proxyUrl() != null) {
			env.put("HTTPS_PROXY", properties.proxyUrl());
			env.put("HTTP_PROXY", properties.proxyUrl());
		}
		env.keySet().stream().sorted().forEach(name -> {
			argv.add("-e");
			argv.add(name);
		});
		argv.add(properties.image());
		CommandResult result = docker.run(argv, env, DOCKER_TIMEOUT);
		String handle = result.stdout().strip();
		if (result.exitCode() != 0 || !CONTAINER_ID.matcher(handle).matches()) {
			throw new WorkerStartException("docker run failed");
		}
		return handle;
	}

	@Override
	public void stop(String handle) {
		if (handle != null && CONTAINER_ID.matcher(handle).matches()) {
			docker.run(List.of("docker", "kill", handle), Map.of(), DOCKER_TIMEOUT);
		}
	}

	@Override
	public boolean isAlive(String handle) {
		if (handle == null || !CONTAINER_ID.matcher(handle).matches()) {
			return false;
		}
		CommandResult result = docker.run(List.of("docker", "inspect", "-f", "{{.State.Running}}", handle), Map.of(),
				DOCKER_TIMEOUT);
		return result.exitCode() == 0 && result.stdout().strip().equals("true");
	}

}
