package com.projectbrain.delivery;

import java.time.Duration;
import java.util.List;
import java.util.Map;

/** Runs a program without a shell. env adds to the program's environment and is never written to a log. */
interface CommandExecutor {

	record CommandResult(int exitCode, String stdout) {
	}

	CommandResult run(List<String> argv, Map<String, String> env, Duration timeout);

}
