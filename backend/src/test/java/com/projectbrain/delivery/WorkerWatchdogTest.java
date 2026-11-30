package com.projectbrain.delivery;

import static org.assertj.core.api.Assertions.assertThat;

import java.util.List;
import java.util.UUID;
import java.util.concurrent.CopyOnWriteArrayList;

import com.projectbrain.agent.AgentRunRecovery;
import com.projectbrain.support.CodingRunSeed;
import com.projectbrain.support.CodingRunSeed.Run;
import com.projectbrain.support.TeamApiTestBase;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.test.context.SpringBootTest;
import org.springframework.boot.test.context.TestConfiguration;
import org.springframework.context.annotation.Bean;
import org.springframework.context.annotation.Import;
import org.springframework.context.annotation.Primary;
import org.springframework.test.context.TestPropertySource;

@SpringBootTest
@Import(WorkerWatchdogTest.FakeRunnerConfig.class)
@TestPropertySource(properties = { "SUPABASE_URL=http://127.0.0.1:1", "APP_CORS_ALLOWED_ORIGINS=http://localhost:5173",
		"projectbrain.worker.watchdog-enabled=false" })
class WorkerWatchdogTest extends TeamApiTestBase {

	@Autowired
	private WorkerWatchdog watchdog;

	@Autowired
	private FakeRunner runner;

	@Autowired
	private AgentRunRecovery recovery;

	@BeforeEach
	void reset() {
		runner.stopped.clear();
	}

	@Test
	void aSilentWorkerIsStoppedAndItsRunFails() throws Exception {
		Run run = running("now() - interval '3 minutes'", "now() - interval '5 minutes'");

		watchdog.check();

		assertThat(status(run)).isEqualTo("FAILED HEARTBEAT_LOST");
		assertThat(runner.stopped).contains("container-" + run.id());
		assertThat(countRows("SELECT count(*) FROM brain.tasks WHERE id = ? AND status = 'TODO'", run.task())).isEqualTo(1);
		assertThat(countRows("SELECT count(*) FROM brain.access_tokens WHERE ai_run_id = ? AND revoked_at IS NULL",
				run.id())).isZero();
	}

	@Test
	void aWorkerPastItsTimeIsStopped() throws Exception {
		Run run = running("now()", "now() - interval '21 minutes'");

		watchdog.check();

		assertThat(status(run)).isEqualTo("FAILED TIME_CAP");
		assertThat(runner.stopped).contains("container-" + run.id());
	}

	@Test
	void aHealthyWorkerIsLeftAlone() throws Exception {
		Run run = running("now() - interval '30 seconds'", "now() - interval '5 minutes'");

		watchdog.check();

		assertThat(status(run)).isEqualTo("RUNNING null");
		assertThat(runner.stopped).doesNotContain("container-" + run.id());
	}

	@Test
	void aTicketNobodyClaimedFailsTheRun() throws Exception {
		Run run = CodingRunSeed.codingRun();
		execute("UPDATE brain.worker_tickets SET expires_at = now() - interval '1 second' WHERE ai_run_id = ?", run.id());

		watchdog.check();

		assertThat(status(run)).isEqualTo("FAILED WORKER_START_FAILED");
	}

	@Test
	void startupRecoveryStopsTheWorkersOfAbandonedRuns() throws Exception {
		Run run = running("now()", "now()");

		recovery.recover();

		assertThat(status(run)).isEqualTo("FAILED ABANDONED");
		assertThat(runner.stopped).contains("container-" + run.id());
	}

	/** A claimed coding run whose worker last reported at heartbeat and started at started. */
	private static Run running(String heartbeat, String started) throws Exception {
		Run run = CodingRunSeed.codingRun();
		execute("UPDATE brain.worker_tickets SET used_at = now() WHERE ai_run_id = ?", run.id());
		execute("UPDATE brain.ai_runs SET status = 'RUNNING', started_at = " + started + ", last_heartbeat_at = "
				+ heartbeat + ", worker_handle = ? WHERE id = ?", "container-" + run.id(), run.id());
		execute("INSERT INTO brain.access_tokens (id, user_id, organization_id, name, token_hash, display_prefix, scope, "
				+ "expires_at, kind, ai_run_id, allowed_tools) VALUES (?, ?, ?, 'Run', ?, 'pb_run00', 'READ', "
				+ "now() + interval '1 hour', 'AGENT_RUN', ?, ARRAY['list_tasks'])", UUID.randomUUID(), run.owner(),
				run.org(), (UUID.randomUUID().toString() + UUID.randomUUID()).replace("-", ""), run.id());
		return run;
	}

	private static String status(Run run) throws Exception {
		try (var admin = adminConnection();
				var statement = admin.prepareStatement("SELECT status, error_code FROM brain.ai_runs WHERE id = ?")) {
			statement.setObject(1, run.id());
			try (var rows = statement.executeQuery()) {
				rows.next();
				return rows.getString(1) + " " + rows.getString(2);
			}
		}
	}

	@TestConfiguration
	static class FakeRunnerConfig {

		@Bean
		@Primary
		FakeRunner fakeWorkerRunner() {
			return new FakeRunner();
		}

	}

	static class FakeRunner implements WorkerRunner {

		final List<String> stopped = new CopyOnWriteArrayList<>();

		@Override
		public String start(WorkerStart start) {
			return "container-" + start.runId();
		}

		@Override
		public void stop(String handle) {
			stopped.add(handle);
		}

		@Override
		public boolean isAlive(String handle) {
			return true;
		}

	}

}
