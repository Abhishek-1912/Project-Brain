package com.projectbrain.delivery;

import org.springframework.boot.context.properties.ConfigurationProperties;

/** Limits and placement of coding workers. */
@ConfigurationProperties("projectbrain.worker")
record WorkerProperties(Integer timeSeconds, Integer maxSteps, Integer commandSeconds, String runner, String image,
		String network, String proxyUrl, String backendUrl, Double cpus, Integer memoryMb, Integer diskMb,
		Integer maxConcurrent, Integer heartbeatSeconds, String workersRepo, Long workersInstallationId,
		String workersRef, Boolean watchdogEnabled) {

	WorkerProperties {
		timeSeconds = timeSeconds == null ? 1200 : timeSeconds;
		maxSteps = maxSteps == null ? 40 : maxSteps;
		commandSeconds = commandSeconds == null ? 300 : commandSeconds;
		runner = runner == null || runner.isBlank() ? "docker" : runner.strip().toLowerCase();
		image = image == null || image.isBlank() ? "project-brain-worker:local" : image.strip();
		network = network == null || network.isBlank() ? "pb-worker-net" : network.strip();
		proxyUrl = proxyUrl == null || proxyUrl.isBlank() ? null : proxyUrl.strip();
		backendUrl = backendUrl == null || backendUrl.isBlank() ? "http://host.docker.internal:8080"
				: backendUrl.strip();
		cpus = cpus == null ? 2.0 : cpus;
		memoryMb = memoryMb == null ? 2048 : memoryMb;
		diskMb = diskMb == null ? 5120 : diskMb;
		maxConcurrent = maxConcurrent == null ? 1 : maxConcurrent;
		heartbeatSeconds = heartbeatSeconds == null ? 120 : heartbeatSeconds;
		workersRepo = workersRepo == null || workersRepo.isBlank() ? null : workersRepo.strip();
		workersRef = workersRef == null || workersRef.isBlank() ? "main" : workersRef.strip();
		watchdogEnabled = watchdogEnabled == null || watchdogEnabled;
	}

	WorkerLimits limits() {
		return new WorkerLimits(timeSeconds, cpus, memoryMb * 1024L * 1024L, diskMb * 1024L * 1024L);
	}

}
