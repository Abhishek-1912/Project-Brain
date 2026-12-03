package com.projectbrain.requirement;

import java.util.Map;
import java.util.UUID;

import com.projectbrain.audit.api.AuditLog;
import com.projectbrain.organization.api.OrgTx;
import com.projectbrain.project.api.ProjectLookup;
import com.projectbrain.project.api.ProjectStatus;
import com.projectbrain.requirement.AiServiceClient.AiUsage;
import com.projectbrain.shared.web.ConflictException;
import com.projectbrain.shared.web.ForbiddenException;
import com.projectbrain.shared.web.NotFoundException;
import jakarta.annotation.PreDestroy;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.core.task.TaskRejectedException;
import org.springframework.scheduling.concurrent.ThreadPoolTaskExecutor;
import org.springframework.stereotype.Component;

/** Holds no database transaction during the AI call, and re-checks access before saving its result. */
@Component
class AiRunWorker {

	private static final Logger log = LoggerFactory.getLogger(AiRunWorker.class);

	private static final int THREADS = 2;

	private static final int QUEUE = 20;

	private static final long[] FAIL_RETRY_MILLIS = { 250, 1000, 3000 };

	private final OrgTx orgTx;

	private final AiRunStore store;

	private final AnalysisRunner analysis;

	private final ArchitectureRunner architecture;

	private final RequirementExtractionRunner requirements;

	private final AuditLog auditLog;

	private final StoryBacklogRunner backlog;

	private final ThreadPoolTaskExecutor executor;

	AiRunWorker(OrgTx orgTx, AiRunStore store, AnalysisRunner analysis, ArchitectureRunner architecture, AuditLog auditLog,
			RequirementExtractionRunner requirements, StoryBacklogRunner backlog) {
		this.backlog = backlog;
		this.requirements = requirements;
		this.orgTx = orgTx;
		this.store = store;
		this.analysis = analysis;
		this.architecture = architecture;
		this.auditLog = auditLog;
		this.executor = new ThreadPoolTaskExecutor();
		executor.setCorePoolSize(THREADS);
		executor.setMaxPoolSize(THREADS);
		executor.setQueueCapacity(QUEUE);
		executor.setThreadNamePrefix("ai-run-");
		executor.initialize();
	}

	/** Returns false, with the run marked failed, when too many runs are already waiting. */
	boolean submit(Job job) {
		try {
			executor.execute(() -> run(job));
			return true;
		}
		catch (TaskRejectedException ex) {
			fail(job, "SERVICE_BUSY", null);
			return false;
		}
	}

	@PreDestroy
	void stop() {
		executor.shutdown();
	}

	private void run(Job job) {
		try {
			if ("ARCHITECTURE".equals(job.runType())) {
				architecture.run(job);
			}
			else if ("REQUIREMENTS".equals(job.runType())) {
				requirements.run(job);
			}
			else if ("STORIES".equals(job.runType())) {
				backlog.run(job);
			}
			else {
				analysis.run(job);
			}
		}
		catch (RuntimeException ex) {
			failed(job, ex, ex instanceof AiServiceException service ? service.usage() : null);
		}
		catch (Throwable ex) {
			// An Error must not leave the document blocked by a run that can never finish.
			log.error("AI run {} failed: {}", job.runId(), ex.getClass().getSimpleName());
			fail(job, "INTERNAL_ERROR", null);
		}
	}

	private void failed(Job job, RuntimeException ex, AiUsage usage) {
		String code = errorCode(ex);
		if ("INTERNAL_ERROR".equals(code)) {
			log.error("AI run {} failed: {}", job.runId(), ex.getClass().getSimpleName());
		}
		fail(job, code, usage);
	}

	/** Retries, because a run left active blocks its document until the next restart. */
	private void fail(Job job, String code, AiUsage usage) {
		for (int attempt = 0; attempt <= FAIL_RETRY_MILLIS.length; attempt++) {
			try {
				orgTx.withOrgContext(job.actor(), job.orgId(), () -> {
					if (store.fail(job.orgId(), job.runId(), code, usage)) {
						auditLog.recordAs(job.actor(), job.orgId(), "AI_RUN_FAILED", "AI_RUN", job.runId(),
								Map.of("runType", job.runType(), "errorCode", code));
					}
					return null;
				});
				return;
			}
			catch (RuntimeException ex) {
				log.error("Could not mark AI run {} failed: {}", job.runId(), ex.getClass().getSimpleName());
				if (attempt == FAIL_RETRY_MILLIS.length || !pause(FAIL_RETRY_MILLIS[attempt])) {
					return;
				}
			}
		}
	}

	private static boolean pause(long millis) {
		try {
			Thread.sleep(millis);
			return true;
		}
		catch (InterruptedException ex) {
			Thread.currentThread().interrupt();
			return false;
		}
	}

	private static String errorCode(RuntimeException ex) {
		if (ex instanceof AiServiceException service) {
			return service.code();
		}
		if (ex instanceof InvalidAiOutputException) {
			return "INVALID_OUTPUT";
		}
		if (ex instanceof ForbiddenException || ex instanceof NotFoundException) {
			return "ACCESS_REVOKED";
		}
		if (ex instanceof ConflictException) {
			return "PROJECT_ARCHIVED";
		}
		return "INTERNAL_ERROR";
	}

	/** approverRoleId is set only for architecture runs, which store it on the version they create. */
	record Job(UUID runId, UUID orgId, UUID projectId, UUID documentId, UUID actor, String runType, UUID approverRoleId) {

		Job(UUID runId, UUID orgId, UUID projectId, UUID documentId, UUID actor, String runType) {
			this(runId, orgId, projectId, documentId, actor, runType, null);
		}

	}

}
