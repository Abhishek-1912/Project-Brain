package com.projectbrain.delivery.api;

import java.util.Optional;
import java.util.UUID;

/** Starting and stopping the worker of a coding run. Each method manages its own transactions. */
public interface CodingRuns {

	/** A checked repository and a held worker slot for one run that has not been saved yet. */
	record Reservation(UUID orgId, UUID taskId, UUID runId, boolean qa) {

		public Reservation(UUID orgId, UUID taskId, UUID runId) {
			this(orgId, taskId, runId, false);
		}

	}

	/**
	 * For a task whose contract asks for a pull request: checks the linked repository can be reached and holds a worker
	 * slot. Empty for any other task. Throws ConflictException with a plain message when the run cannot start.
	 */
	Optional<Reservation> reserve(UUID orgId, UUID taskId, UUID runId);

	/**
	 * For a QA run on a task with an open pull request: checks the repository can be reached and holds a worker slot.
	 * Empty when the task has no open pull request, so the QA agent writes test cases as text instead.
	 */
	Optional<Reservation> reserveQa(UUID orgId, UUID taskId, UUID runId);

	/** After the run is saved: opens or reuses the pull request and starts the worker. Ends the run if that fails. */
	void launch(Reservation reservation, UUID actor);

	/** The run was not saved after all. */
	void cancel(Reservation reservation);

	/** Must run inside an organization transaction. */
	boolean isCodingRun(UUID orgId, UUID runId);

	/** Stops the run's worker and frees its slot. The run itself must already be ended. */
	void stopWorker(UUID orgId, UUID runId);

}
