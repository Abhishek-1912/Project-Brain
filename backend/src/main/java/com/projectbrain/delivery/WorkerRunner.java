package com.projectbrain.delivery;

/** Where coding workers run: local Docker, GitHub Actions, and later a cloud server or a managed sandbox. */
interface WorkerRunner {

	/** Returns a handle for stop and isAlive. Throws WorkerStartException if the worker could not start. */
	String start(WorkerStart start);

	/** Best effort; a worker that already ended is fine. */
	void stop(String handle);

	boolean isAlive(String handle);

}
