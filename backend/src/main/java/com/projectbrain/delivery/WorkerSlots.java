package com.projectbrain.delivery;

import java.util.Set;
import java.util.UUID;
import java.util.concurrent.ConcurrentHashMap;

import org.springframework.stereotype.Component;

/** How many coding workers may run at once on this server. Kept in memory, so it assumes one backend instance. */
@Component
class WorkerSlots {

	private final Set<UUID> running = ConcurrentHashMap.newKeySet();

	private final int max;

	WorkerSlots(WorkerProperties properties) {
		this.max = properties.maxConcurrent();
	}

	synchronized boolean tryAcquire(UUID runId) {
		if (running.contains(runId)) {
			return true;
		}
		if (running.size() >= max) {
			return false;
		}
		running.add(runId);
		return true;
	}

	synchronized void release(UUID runId) {
		running.remove(runId);
	}

}
