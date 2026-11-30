package com.projectbrain.delivery;

import java.io.IOException;
import java.nio.charset.StandardCharsets;
import java.time.Duration;
import java.util.List;
import java.util.Map;
import java.util.concurrent.TimeUnit;

class ProcessCommandExecutor implements CommandExecutor {

	@Override
	public CommandResult run(List<String> argv, Map<String, String> env, Duration timeout) {
		ProcessBuilder builder = new ProcessBuilder(argv).redirectErrorStream(false)
			.redirectError(ProcessBuilder.Redirect.DISCARD);
		builder.environment().putAll(env);
		try {
			Process process = builder.start();
			byte[] out = process.getInputStream().readNBytes(64 * 1024);
			if (!process.waitFor(timeout.toMillis(), TimeUnit.MILLISECONDS)) {
				process.destroyForcibly();
				return new CommandResult(-1, "");
			}
			return new CommandResult(process.exitValue(), new String(out, StandardCharsets.UTF_8));
		}
		catch (IOException ex) {
			return new CommandResult(-1, "");
		}
		catch (InterruptedException ex) {
			Thread.currentThread().interrupt();
			return new CommandResult(-1, "");
		}
	}

}
