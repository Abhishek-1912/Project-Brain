package com.projectbrain.requirement;

import java.util.ArrayList;
import java.util.List;
import java.util.Map;
import java.util.function.Supplier;

import com.projectbrain.audit.api.AuditLog;
import com.projectbrain.organization.api.OrgTx;
import com.projectbrain.organization.api.Permission;
import com.projectbrain.project.api.ProjectLookup;
import com.projectbrain.project.api.ProjectStatus;
import com.projectbrain.requirement.AiServiceClient.AiUsage;
import com.projectbrain.requirement.AiServiceClient.AnalysisParts;
import com.projectbrain.requirement.AiServiceClient.GeneratedResult;
import com.projectbrain.requirement.AnalysisService.AnalysisInput;
import com.projectbrain.shared.web.ConflictException;
import org.springframework.stereotype.Component;
import tools.jackson.databind.JsonNode;
import tools.jackson.databind.json.JsonMapper;

/**
 * Analyzes a document in one request when it fits. A larger one is read part by part and then combined; each finished
 * part is stored at once, so a failure loses only the request in flight. No transaction is held during an AI call.
 */
@Component
class AnalysisRunner {

	private final OrgTx orgTx;

	private final AiRunStore runs;

	private final AnalysisService analyses;

	private final RequirementInventoryService inventory;

	private final AiServiceClient ai;

	private final ProjectLookup projects;

	private final AuditLog auditLog;

	private final ProviderPatience patience;

	private final JsonMapper json;

	AnalysisRunner(OrgTx orgTx, AiRunStore runs, AnalysisService analyses, RequirementInventoryService inventory,
			AiServiceClient ai, ProjectLookup projects, AuditLog auditLog, ProviderPatience patience, JsonMapper json) {
		this.orgTx = orgTx;
		this.runs = runs;
		this.analyses = analyses;
		this.inventory = inventory;
		this.ai = ai;
		this.projects = projects;
		this.auditLog = auditLog;
		this.patience = patience;
		this.json = json;
	}

	void run(AiRunWorker.Job job) {
		AnalysisInput input = write(job, () -> {
			if (!runs.markRunning(job.orgId(), job.runId())) {
				throw new IllegalStateException("Run is no longer queued");
			}
			return analyses.loadInput(job.orgId(), job.documentId());
		});
		AnalysisParts split = ai.analysisParts(input.text(), input.requirements());
		List<String> parts = split.parts();
		if (parts.isEmpty()) {
			finish(job, input, ask(job, () -> ai.analyze(input.text(), input.answers(), input.alreadyAsked(),
					input.requirements())), null, 1);
			return;
		}
		// The key covers what each part is sent, so a retry reuses only parts that still apply.
		String fingerprint = RunInputs
			.sha256("analysis" + split.promptVersion() + json.writeValueAsString(List.of(parts, input.answers())));
		Map<Integer, JsonNode> done = write(job,
				() -> inventory.partResults(job.orgId(), job.documentId(), fingerprint));
		// The last step combines the parts.
		int total = parts.size() + 1;
		List<JsonNode> results = new ArrayList<>();
		for (int part = 0; part < parts.size(); part++) {
			JsonNode stored = done.get(part);
			if (stored != null) {
				results.add(stored);
				continue;
			}
			int number = part;
			step(job, number + 1, total);
			GeneratedResult generated = ask(job,
					() -> ai.analyzePart(parts.get(number), number + 1, parts.size(), input.answers()));
			try {
				write(job, () -> {
					AnalysisService.validate(generated.result());
					inventory.savePart(job.orgId(), job.documentId(), fingerprint, number, generated.result());
					runs.addUsage(job.orgId(), job.runId(), generated.usage());
					return null;
				});
			}
			catch (InvalidAiOutputException ex) {
				// A rejected part was still paid for.
				throw new AiServiceException("INVALID_OUTPUT", generated.usage());
			}
			results.add(generated.result());
		}
		step(job, total, total);
		finish(job, input, ask(job, () -> ai.combineAnalysis(results, input.answers(), input.alreadyAsked(),
				input.requirements())), fingerprint, total);
	}

	private void finish(AiRunWorker.Job job, AnalysisInput input, GeneratedResult generated, String fingerprint,
			int requests) {
		// Counted first, so a result that cannot be saved still records what it spent.
		write(job, () -> {
			runs.addUsage(job.orgId(), job.runId(), generated.usage());
			return null;
		});
		write(job, () -> {
			analyses.save(job.orgId(), job.documentId(), job.runId(), job.actor(), generated.result());
			runs.setFingerprint(job.orgId(), job.runId(), input.fingerprint());
			if (fingerprint != null) {
				inventory.clearParts(job.orgId(), job.documentId(), fingerprint);
			}
			if (!runs.succeedKeepingUsage(job.orgId(), job.runId())) {
				throw new IllegalStateException("Run is no longer running");
			}
			auditLog.recordAs(job.actor(), job.orgId(), "AI_RUN_SUCCEEDED", "AI_RUN", job.runId(),
					Map.of("runType", job.runType(), "requests", requests));
			return null;
		});
	}

	private GeneratedResult ask(AiRunWorker.Job job, Supplier<GeneratedResult> request) {
		return patience.call(request, (AiUsage usage) -> write(job, () -> {
			runs.addUsage(job.orgId(), job.runId(), usage);
			return null;
		}));
	}

	private void step(AiRunWorker.Job job, int number, int total) {
		write(job, () -> {
			runs.setStep(job.orgId(), job.runId(), "PART_" + number + "_OF_" + total);
			return null;
		});
	}

	private <T> T write(AiRunWorker.Job job, Supplier<T> work) {
		return orgTx.inOrgAs(job.actor(), job.orgId(), Permission.MANAGE_PROJECTS, () -> {
			if (projects.requireStatus(job.orgId(), job.projectId()) == ProjectStatus.ARCHIVED) {
				throw new ConflictException("The project is archived.");
			}
			return work.get();
		});
	}

}
