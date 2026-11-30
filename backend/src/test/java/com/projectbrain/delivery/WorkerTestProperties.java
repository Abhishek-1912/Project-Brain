package com.projectbrain.delivery;

/** Worker settings as the defaults give them, for unit tests. */
final class WorkerTestProperties {

	private WorkerTestProperties() {
	}

	static WorkerProperties defaults() {
		return new WorkerProperties(null, null, null, null, null, null, "http://pb-worker-proxy:3128", null, null, null,
				null, null, null, "acme/workers", 9L, null, null);
	}

}
