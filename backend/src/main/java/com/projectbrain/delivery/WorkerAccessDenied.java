package com.projectbrain.delivery;

/** The worker's ticket or token does not give it this run. Always answered with the same 401. */
class WorkerAccessDenied extends RuntimeException {

	WorkerAccessDenied() {
		super("This worker cannot use this run.");
	}

}
