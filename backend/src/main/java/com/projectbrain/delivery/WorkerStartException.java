package com.projectbrain.delivery;

class WorkerStartException extends RuntimeException {

	WorkerStartException(String reason) {
		super("The worker could not start: " + reason);
	}

}
