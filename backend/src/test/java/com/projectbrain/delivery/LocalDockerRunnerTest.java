package com.projectbrain.delivery;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;

import java.time.Duration;
import java.util.ArrayList;
import java.util.List;
import java.util.Map;
import java.util.UUID;

import com.projectbrain.delivery.CommandExecutor.CommandResult;
import org.junit.jupiter.api.Test;

class LocalDockerRunnerTest {

	private static final String CONTAINER = "0123456789abcdef0123456789abcdef0123456789abcdef0123456789abcdef";

	private final UUID run = UUID.randomUUID();

	private final RecordingExecutor docker = new RecordingExecutor();

	private final LocalDockerRunner runner = new LocalDockerRunner(docker, WorkerTestProperties.defaults());

	private final WorkerStart start = new WorkerStart(run, "pbw_secret-ticket", "http://host.docker.internal:8080",
			new WorkerLimits(1200, 2.0, 2048L * 1024 * 1024, 5120L * 1024 * 1024));

	@Test
	void startsTheImageWithEveryLimitAndNoHostAccess() {
		String handle = runner.start(start);

		assertThat(handle).isEqualTo(CONTAINER);
		Call call = docker.calls.get(1);
		assertThat(call.argv()).startsWith("docker", "run", "-d", "--rm");
		assertThat(String.join(" ", call.argv())).contains("--label projectbrain.run=" + run)
			.contains("--cpus 2.0")
			.contains("--memory 2048m")
			.contains("--memory-swap 2048m")
			.contains("--pids-limit 512")
			.contains("--read-only")
			.contains("--user 10001")
			.contains("--network pb-worker-net")
			.contains("--security-opt no-new-privileges")
			.contains("--cap-drop ALL")
			.contains("-e PB_TICKET")
			.endsWith("project-brain-worker:local");
		assertThat(call.argv()).doesNotContain("-v", "--privileged")
			.noneMatch(arg -> arg.contains("docker.sock"))
			.noneMatch(arg -> arg.contains("pbw_secret-ticket"));
		assertThat(call.env()).containsEntry("PB_TICKET", "pbw_secret-ticket")
			.containsEntry("PB_RUN_ID", run.toString())
			.containsEntry("PB_BACKEND_URL", "http://host.docker.internal:8080")
			.containsEntry("HTTPS_PROXY", "http://pb-worker-proxy:3128");
	}

	@Test
	void refusesToStartWithoutTheWorkerNetwork() {
		docker.networkExists = false;

		assertThatThrownBy(() -> runner.start(start)).isInstanceOf(WorkerStartException.class);
		assertThat(docker.calls).hasSize(1);
	}

	@Test
	void aFailedDockerRunIsAStartFailure() {
		docker.runExit = 125;

		assertThatThrownBy(() -> runner.start(start)).isInstanceOf(WorkerStartException.class);
	}

	@Test
	void stopsAndChecksTheContainer() {
		runner.stop(CONTAINER);
		assertThat(docker.calls.get(0).argv()).containsExactly("docker", "kill", CONTAINER);

		docker.inspectOut = "true\n";
		assertThat(runner.isAlive(CONTAINER)).isTrue();
		docker.inspectOut = "false\n";
		assertThat(runner.isAlive(CONTAINER)).isFalse();
	}

	@Test
	void ignoresAHandleThatIsNotAContainerId() {
		runner.stop("--help; rm -rf /");

		assertThat(docker.calls).isEmpty();
	}

	@Test
	void theTicketNeverPrints() {
		assertThat(start.toString()).doesNotContain("pbw_secret-ticket");
	}

	private record Call(List<String> argv, Map<String, String> env) {
	}

	private static final class RecordingExecutor implements CommandExecutor {

		final List<Call> calls = new ArrayList<>();

		boolean networkExists = true;

		int runExit = 0;

		String inspectOut = "true\n";

		@Override
		public CommandResult run(List<String> argv, Map<String, String> env, Duration timeout) {
			calls.add(new Call(List.copyOf(argv), Map.copyOf(env)));
			if (argv.contains("network")) {
				return new CommandResult(networkExists ? 0 : 1, "");
			}
			if (argv.get(1).equals("run")) {
				return new CommandResult(runExit, runExit == 0 ? CONTAINER + "\n" : "");
			}
			if (argv.get(1).equals("inspect")) {
				return new CommandResult(0, inspectOut);
			}
			return new CommandResult(0, "");
		}

	}

}
