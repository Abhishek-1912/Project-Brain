package com.projectbrain.quality.api;

/** Counts from the worker's final test and lint run. Any value may be null when it was not measured. */
public record AutomatedResults(Integer testsPassed, Integer testsFailed, Integer testsSkipped, Boolean lintPassed,
		String outputTail) {
}
