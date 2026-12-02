package com.projectbrain.requirement;

import java.util.ArrayList;
import java.util.LinkedHashMap;
import java.util.LinkedHashSet;
import java.util.List;
import java.util.Map;
import java.util.Set;
import java.util.UUID;
import java.util.function.Supplier;

import com.projectbrain.audit.api.AuditLog;
import com.projectbrain.organization.api.OrgTx;
import com.projectbrain.organization.api.Permission;
import com.projectbrain.project.api.ProjectLookup;
import com.projectbrain.project.api.ProjectStatus;
import com.projectbrain.requirement.AiServiceClient.GeneratedResult;
import com.projectbrain.requirement.AiServiceClient.ModuleStoriesRequest;
import com.projectbrain.requirement.AiServiceClient.RequirementDetail;
import com.projectbrain.requirement.AiServiceClient.StoriesRequest;
import com.projectbrain.requirement.BacklogService.Module;
import com.projectbrain.requirement.StoryService.StoryInput;
import com.projectbrain.shared.web.ConflictException;
import org.springframework.stereotype.Component;
import tools.jackson.databind.JsonNode;
import tools.jackson.databind.json.JsonMapper;
import tools.jackson.databind.node.ArrayNode;
import tools.jackson.databind.node.ObjectNode;

/**
 * Writes stories module by module from the requirement inventory, then asks again for any requirement no story
 * delivers. Each finished call is stored at once, so a rate limit loses only the call in flight.
 */
@Component
class StoryBacklogRunner {

	static final int PER_CALL = 12;

	private static final int GAP_ROUNDS = 2;

	private static final int MAX_KEPT_TITLES = 200;

	private final OrgTx orgTx;

	private final AiRunStore runs;

	private final StoryService stories;

	private final BacklogService backlog;

	private final RequirementInventoryService inventory;

	private final AiServiceClient ai;

	private final ProjectLookup projects;

	private final AuditLog auditLog;

	private final JsonMapper json;

	StoryBacklogRunner(OrgTx orgTx, AiRunStore runs, StoryService stories, BacklogService backlog,
			RequirementInventoryService inventory, AiServiceClient ai, ProjectLookup projects, AuditLog auditLog,
			JsonMapper json) {
		this.orgTx = orgTx;
		this.runs = runs;
		this.stories = stories;
		this.backlog = backlog;
		this.inventory = inventory;
		this.ai = ai;
		this.projects = projects;
		this.auditLog = auditLog;
		this.json = json;
	}

	/** True when the document has requirements to write stories from. */
	boolean applies(AiRunWorker.Job job) {
		return write(job, () -> !backlog.modules(job.orgId(), job.documentId()).isEmpty());
	}

	private record Start(StoryInput input, List<Module> modules, List<String> constraints, Set<String> delivered) {
	}

	void run(AiRunWorker.Job job) {
		Start start = write(job, () -> {
			if (!runs.markRunning(job.orgId(), job.runId())) {
				throw new IllegalStateException("Run is no longer queued");
			}
			return new Start(stories.loadInput(job.orgId(), job.documentId()),
					backlog.modules(job.orgId(), job.documentId()), backlog.constraints(job.orgId(), job.documentId()),
					stories.deliveredByKeptStories(job.orgId(), job.documentId()));
		});
		// The key covers everything the calls are made from, so a retry reuses only results that still apply.
		String fingerprint = RunInputs.sha256("stories" + json.writeValueAsString(start));
		Map<Integer, JsonNode> done = write(job, () -> inventory.partResults(job.orgId(), job.documentId(), fingerprint));
		StoriesRequest request = start.input().request();
		List<ObjectNode> written = new ArrayList<>();
		Set<String> delivered = new LinkedHashSet<>(start.delivered());
		int part = 0;
		for (int round = 0; round <= GAP_ROUNDS; round++) {
			List<Module> calls = batches(start.modules(), delivered);
			if (calls.isEmpty()) {
				break;
			}
			int total = part + calls.size();
			for (Module call : calls) {
				int number = part++;
				JsonNode result = done.get(number);
				if (result == null) {
					write(job, () -> {
						runs.setStep(job.orgId(), job.runId(), "PART_" + (number + 1) + "_OF_" + total);
						return null;
					});
					List<String> titles = new ArrayList<>(request.keptStoryTitles());
					written.forEach(story -> titles.add(story.path("title").asString("")));
					GeneratedResult generated = ai.generateModuleStories(new ModuleStoriesRequest(
							request.analysis().path("summary").asString(""), call.name(), call.requirements(),
							start.constraints().stream().limit(80).toList(), request.answers(), request.activeJobRoles(),
							request.rejectionComments(), titles.stream().limit(MAX_KEPT_TITLES).toList()));
					try {
						write(job, () -> {
							stories.validateModule(generated.result());
							inventory.savePart(job.orgId(), job.documentId(), fingerprint, number, generated.result());
							runs.addUsage(job.orgId(), job.runId(), generated.usage());
							return null;
						});
					}
					catch (InvalidAiOutputException ex) {
						throw new AiServiceException("INVALID_OUTPUT", generated.usage());
					}
					result = generated.result();
				}
				Set<String> asked = new LinkedHashSet<>();
				call.requirements().forEach(requirement -> asked.add(requirement.code()));
				for (JsonNode story : result.get("stories")) {
					ObjectNode copy = (ObjectNode) story.deepCopy();
					copy.put("epic", result.get("epic").asString());
					ArrayNode codes = copy.putArray("requirementIds");
					story.path("requirementIds").forEach(code -> {
						if (asked.contains(code.asString())) {
							codes.add(code.asString());
							delivered.add(code.asString());
						}
					});
					if (!codes.isEmpty()) {
						written.add(copy);
					}
				}
			}
		}
		int parts = part;
		write(job, () -> {
			if (!written.isEmpty()) {
				ObjectNode all = json.createObjectNode();
				all.putArray("stories").addAll(written);
				stories.save(job.orgId(), job.projectId(), job.documentId(), job.runId(), start.input().analysisId(),
						job.actor(), all);
			}
			inventory.clearParts(job.orgId(), job.documentId(), fingerprint);
			if (!runs.succeedKeepingUsage(job.orgId(), job.runId())) {
				throw new IllegalStateException("Run is no longer running");
			}
			auditLog.recordAs(job.actor(), job.orgId(), "AI_RUN_SUCCEEDED", "AI_RUN", job.runId(),
					Map.of("runType", "STORIES", "stories", written.size(), "parts", parts));
			return null;
		});
	}

	/** Groups the requirements no story delivers yet by module, a manageable number at a time. */
	static List<Module> batches(List<Module> requirements, Set<String> delivered) {
		Map<String, List<RequirementDetail>> byModule = new LinkedHashMap<>();
		for (Module module : requirements) {
			for (RequirementDetail requirement : module.requirements()) {
				if (!delivered.contains(requirement.code())) {
					byModule.computeIfAbsent(module.name(), unused -> new ArrayList<>()).add(requirement);
				}
			}
		}
		List<Module> batches = new ArrayList<>();
		byModule.forEach((name, list) -> {
			for (int from = 0; from < list.size(); from += PER_CALL) {
				batches.add(new Module(name, List.copyOf(list.subList(from, Math.min(from + PER_CALL, list.size())))));
			}
		});
		return batches;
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
