package com.projectbrain.delivery;

import java.util.List;
import java.util.UUID;

import com.projectbrain.agent.api.CodingRunSupport;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.jdbc.core.simple.JdbcClient;
import org.springframework.scheduling.annotation.Scheduled;
import org.springframework.stereotype.Component;

/**
 * Ends coding runs whose worker went silent, ran past its time, or never claimed its ticket, and stops the worker.
 * Assumes one backend instance, like the other background jobs.
 */
@Component
class WorkerWatchdog {

	private static final Logger log = LoggerFactory.getLogger(WorkerWatchdog.class);

	private record Stale(UUID runId, UUID orgId, UUID actor, String handle, String reason) {
	}

	private final JdbcClient jdbc;

	private final CodingRunSupport runs;

	private final WorkerRunner runner;

	private final WorkerSlots slots;

	private final WorkerProperties properties;

	private final CodingRunService coding;

	WorkerWatchdog(JdbcClient jdbc, CodingRunSupport runs, WorkerRunner runner, WorkerSlots slots,
			WorkerProperties properties, CodingRunService coding) {
		this.coding = coding;
		this.jdbc = jdbc;
		this.runs = runs;
		this.runner = runner;
		this.slots = slots;
		this.properties = properties;
	}

	@Scheduled(fixedDelayString = "${projectbrain.worker.watchdog-interval:30s}",
			initialDelayString = "${projectbrain.worker.watchdog-interval:30s}")
	void scheduled() {
		if (properties.watchdogEnabled()) {
			check();
		}
	}

	int check() {
		List<Stale> stale = jdbc.sql("""
				SELECT run_id, org_id, requested_by, worker_handle, reason
				FROM brain.stale_coding_runs(:heartbeat, :time)
				""")
			.param("heartbeat", properties.heartbeatSeconds())
			.param("time", properties.timeSeconds())
			.query((row, n) -> new Stale(row.getObject("run_id", UUID.class), row.getObject("org_id", UUID.class),
					row.getObject("requested_by", UUID.class), row.getString("worker_handle"), row.getString("reason")))
			.list();
		for (Stale run : stale) {
			try {
				runs.end(run.orgId(), run.runId(), run.actor(), "FAILED", run.reason());
			}
			catch (RuntimeException ex) {
				log.error("Could not end coding run {}: {}", run.runId(), ex.getClass().getSimpleName());
			}
			finally {
				// Stops the worker, revokes its GitHub token and frees its slot.
				coding.stopWorker(run.orgId(), run.runId());
			}
		}
		return stale.size();
	}

}
