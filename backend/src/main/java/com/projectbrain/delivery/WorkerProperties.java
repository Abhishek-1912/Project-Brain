package com.projectbrain.delivery;

import org.springframework.boot.context.properties.ConfigurationProperties;

/** Limits for coding workers. */
@ConfigurationProperties("projectbrain.worker")
record WorkerProperties(Integer timeSeconds, Integer maxSteps, Integer commandSeconds) {

	WorkerProperties {
		timeSeconds = timeSeconds == null ? 1200 : timeSeconds;
		maxSteps = maxSteps == null ? 40 : maxSteps;
		commandSeconds = commandSeconds == null ? 300 : commandSeconds;
	}

}
