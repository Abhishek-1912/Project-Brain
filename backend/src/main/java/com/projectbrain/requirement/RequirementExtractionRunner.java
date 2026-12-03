package com.projectbrain.requirement;

import java.util.ArrayList;
import java.util.List;
import java.util.Map;
import java.util.Optional;
import java.util.function.Supplier;

import com.projectbrain.audit.api.AuditLog;
import com.projectbrain.organization.api.OrgTx;
import com.projectbrain.organization.api.Permission;
import com.projectbrain.project.api.ProjectLookup;
import com.projectbrain.project.api.ProjectStatus;
import com.projectbrain.requirement.AiServiceClient.GeneratedResult;
import com.projectbrain.requirement.AiServiceClient.RequirementChunks;
import com.projectbrain.shared.web.ConflictException;
import org.springframework.stereotype.Component;
import tools.jackson.databind.JsonNode;

/**
 * Reads a document one part at a time. Each finished part is stored at once, so a rate limit or a provider failure
 * loses only the part in flight. No transaction is held during an AI call.
 */
@Component
class RequirementExtractionRunner {

	private final OrgTx orgTx;

	private final AiRunStore runs;

	private final RequirementInventoryService inventory;

	private final AiServiceClient ai;

	private final ProjectLookup projects;

	private final AuditLog auditLog;

	private final RunInputs inputs;

	private final ProviderPatience patience;

	RequirementExtractionRunner(ProviderPatience patience, OrgTx orgTx, AiRunStore runs, RequirementInventoryService inventory, AiServiceClient ai,
			ProjectLookup projects, AuditLog auditLog, RunInputs inputs) {
		this.patience = patience;
		this.inputs = inputs;
		this.orgTx = orgTx;
		this.runs = runs;
		this.inventory = inventory;
		this.ai = ai;
		this.projects = projects;
		this.auditLog = auditLog;
	}

	void run(AiRunWorker.Job job) {
		Source source = write(job, () -> {
			if (!runs.markRunning(job.orgId(), job.runId())) {
				throw new IllegalStateException("Run is no longer queued");
			}
			return new Source(inventory.documentText(job.orgId(), job.documentId()),
					inventory.documentFile(job.orgId(), job.documentId()));
		});
		String text = reread(source);
		RequirementChunks chunks = ai.requirementChunks(text);
		if (!chunks.chunks().isArray() || chunks.chunks().isEmpty()) {
			throw new InvalidAiOutputException();
		}
		String fingerprint = RunInputs.sha256(chunks.promptVersion() + chunks.chunks());
		Map<Integer, JsonNode> done = write(job, () -> inventory.partResults(job.orgId(), job.documentId(), fingerprint));
		List<JsonNode> results = new ArrayList<>();
		int total = chunks.chunks().size();
		for (int part = 0; part < total; part++) {
			JsonNode stored = done.get(part);
			if (stored != null) {
				results.add(stored);
				continue;
			}
			int number = part;
			write(job, () -> {
				runs.setStep(job.orgId(), job.runId(), "PART_" + (number + 1) + "_OF_" + total);
				return null;
			});
			GeneratedResult generated = patience.call(() -> ai.extractRequirements(chunks.chunks().get(number).get("lines")),
					usage -> write(job, () -> {
						runs.addUsage(job.orgId(), job.runId(), usage);
						return null;
					}));
			try {
				write(job, () -> {
					inventory.validate(generated.result());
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
		write(job, () -> {
			if (!text.equals(source.text())) {
				inventory.replaceText(job.orgId(), job.documentId(), source.text(), text);
			}
			int count = inventory.save(job.orgId(), job.projectId(), job.documentId(), job.runId(), chunks.chunks(),
					results);
			runs.setFingerprint(job.orgId(), job.runId(), inputs.requirements(job.orgId(), job.documentId()));
			if (!runs.succeedKeepingUsage(job.orgId(), job.runId())) {
				throw new IllegalStateException("Run is no longer running");
			}
			auditLog.recordAs(job.actor(), job.orgId(), "AI_RUN_SUCCEEDED", "AI_RUN", job.runId(),
					Map.of("runType", "REQUIREMENTS", "requirements", count, "parts", total));
			return null;
		});
	}

	/**
	 * Reads the stored file again, so a document uploaded earlier gains what the reader keeps now, such as list levels.
	 * Used only when the words are the same; otherwise the stored text stays.
	 */
	private String reread(Source source) {
		if (source.file().isEmpty()) {
			return source.text();
		}
		var file = source.file().get();
		try {
			String fresh = ai.extract(file.name(), file.mediaType(), file.content()).text();
			return words(fresh).equals(words(source.text())) ? fresh : source.text();
		}
		catch (AiServiceException ex) {
			return source.text();
		}
	}

	private static List<String> words(String text) {
		return text.lines().map(String::strip).filter(line -> !line.isEmpty()).toList();
	}

	private record Source(String text, Optional<RequirementService.OriginalFile> file) {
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
