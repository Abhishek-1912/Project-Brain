package com.projectbrain.delivery.api;

/** Lets startup recovery stop the worker of a run it found abandoned. */
public interface WorkerControl {

	void stop(String handle);

}
