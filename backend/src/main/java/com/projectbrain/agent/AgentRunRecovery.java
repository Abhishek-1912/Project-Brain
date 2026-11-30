package com.projectbrain.agent;

import java.util.List;
import java.util.UUID;

import com.projectbrain.agent.AgentRunCompletion.RunRef;
import com.projectbrain.agent.AgentRunStore.ActiveRun;
import com.projectbrain.delivery.api.WorkerControl;
import com.projectbrain.organization.api.OrgTx;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.boot.context.event.ApplicationReadyEvent;
import org.springframework.context.event.EventListener;
import org.springframework.jdbc.core.simple.JdbcClient;
import org.springframework.stereotype.Component;

/** Runs live only in this server's memory, so any run still active at startup can never finish. */
@Component
public class AgentRunRecovery {

	private static final Logger log = LoggerFactory.getLogger(AgentRunRecovery.class);

	private final JdbcClient jdbc;

	private final OrgTx orgTx;

	private final AgentRunCompletion completion;

	private final WorkerControl workers;

	AgentRunRecovery(JdbcClient jdbc, OrgTx orgTx, AgentRunCompletion completion, WorkerControl workers) {
		this.workers = workers;
		this.jdbc = jdbc;
		this.orgTx = orgTx;
		this.completion = completion;
	}

	@EventListener(ApplicationReadyEvent.class)
	void onStartup() {
		int recovered = recover();
		if (recovered > 0) {
			log.warn("Marked {} abandoned agent runs as failed", recovered);
		}
	}

	/**
	 * Fails the abandoned runs, then gives back each task and revokes each token. One failure does not stop the others.
	 * A token also stops working by itself once its run is no longer active.
	 */
	public int recover() {
		List<Abandoned> abandoned = jdbc.sql("""
				SELECT run_id, org_id, task_id, requested_by, previous_task_status, worker_handle
				FROM brain.fail_abandoned_agent_runs()
				""")
			.query((row, rowNumber) -> new Abandoned(
					new RunRef(row.getObject("run_id", UUID.class), row.getObject("org_id", UUID.class),
							row.getObject("requested_by", UUID.class)),
					new ActiveRun(row.getObject("task_id", UUID.class), row.getString("previous_task_status"),
							row.getObject("requested_by", UUID.class)), row.getString("worker_handle")))
			.list();
		for (Abandoned left : abandoned) {
			try {
				// A coding worker may still be running from before the restart.
				workers.stop(left.workerHandle());
			}
			catch (RuntimeException ex) {
				log.error("Could not stop the worker of agent run {}: {}", left.run().runId(),
						ex.getClass().getSimpleName());
			}
			try {
				orgTx.forMaintenance(left.run().actor(), left.run().orgId(), () -> {
					completion.release(left.run(), left.task(), "FAILED", "ABANDONED");
					return null;
				});
			}
			catch (RuntimeException ex) {
				log.error("Could not restore the task of agent run {}: {}", left.run().runId(),
						ex.getClass().getSimpleName());
			}
		}
		return abandoned.size();
	}

	private record Abandoned(RunRef run, ActiveRun task, String workerHandle) {
	}

}
