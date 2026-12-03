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
import com.projectbrain.requirement.AiServiceClient.ReviewedStory;
import com.projectbrain.requirement.AiServiceClient.StoryCheckRequest;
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

	private static final int PER_CHECK = 15;

	private static final int MAX_KEPT_TITLES = 200;

	private static final int CONSTRAINT_CHARS = 6000;

	private static final int TITLE_CHARS = 4000;

	private final OrgTx orgTx;

	private final AiRunStore runs;

	private final StoryService stories;

	private final BacklogService backlog;

	private final RequirementInventoryService inventory;

	private final AiServiceClient ai;

	private final ProjectLookup projects;

	private final AuditLog auditLog;

	private final JsonMapper json;

	private final RunInputs inputs;

	private final ProviderPatience patience;

	StoryBacklogRunner(ProviderPatience patience, OrgTx orgTx, AiRunStore runs, StoryService stories, BacklogService backlog,
			RequirementInventoryService inventory, AiServiceClient ai, ProjectLookup projects, AuditLog auditLog,
			JsonMapper json, RunInputs inputs) {
		this.patience = patience;
		this.inputs = inputs;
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

	private record Start(StoryInput input, List<Module> modules, List<String> constraints, Set<String> delivered,
			String inputs) {
	}

	void run(AiRunWorker.Job job) {
		Start start = write(job, () -> {
			if (!runs.markRunning(job.orgId(), job.runId())) {
				throw new IllegalStateException("Run is no longer queued");
			}
			List<UUID> selection = stories.selection(job.orgId(), job.runId());
			List<Module> modules = backlog.modules(job.orgId(), job.documentId());
			Set<String> delivered;
			if (selection.isEmpty()) {
				delivered = stories.deliveredByKeptStories(job.orgId(), job.documentId());
			}
			else {
				// Only the picked stories' requirements are written again.
				Set<String> wanted = stories.codesOf(job.orgId(), selection);
				delivered = new LinkedHashSet<>();
				for (Module module : modules) {
					for (RequirementDetail requirement : module.requirements()) {
						if (!wanted.contains(requirement.code())) {
							delivered.add(requirement.code());
						}
					}
				}
			}
			// Only a full run can later stand in for the same request.
			String inputsHash = selection.isEmpty() ? inputs.stories(job.orgId(), job.documentId()) : null;
			return new Start(stories.loadInput(job.orgId(), job.documentId()), modules,
					backlog.constraints(job.orgId(), job.documentId()), delivered, inputsHash);
		});
		// The key covers everything the calls are made from, so a retry reuses only results that still apply.
		String fingerprint = RunInputs.sha256("stories" + json.writeValueAsString(start));
		Map<Integer, JsonNode> done = write(job, () -> inventory.partResults(job.orgId(), job.documentId(), fingerprint));
		StoryInput request = start.input();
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
					ModuleStoriesRequest module = new ModuleStoriesRequest(request.summary(), call.name(),
							call.requirements(), shortened(start.constraints().stream().limit(80).toList()), request.answers(),
							request.activeJobRoles(), request.rejectionComments(),
							latest(titles.stream().limit(MAX_KEPT_TITLES).toList()));
					GeneratedResult generated = patience.call(() -> ai.generateModuleStories(module),
							usage -> write(job, () -> {
								runs.addUsage(job.orgId(), job.runId(), usage);
								return null;
							}));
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
					copy.remove("findings");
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
		review(job, start.modules(), written);
		int parts = part;
		try {
			write(job, () -> {
				if (!written.isEmpty()) {
					ObjectNode all = json.createObjectNode();
					all.putArray("stories").addAll(written);
					stories.save(job.orgId(), job.projectId(), job.documentId(), job.runId(), start.input().analysisId(),
							job.actor(), all);
				}
				else if (parts > 0) {
					throw new InvalidAiOutputException();
				}
				inventory.clearParts(job.orgId(), job.documentId(), fingerprint);
				if (start.inputs() != null) {
					runs.setFingerprint(job.orgId(), job.runId(), start.inputs());
				}
				if (!runs.succeedKeepingUsage(job.orgId(), job.runId())) {
					throw new IllegalStateException("Run is no longer running");
				}
				auditLog.recordAs(job.actor(), job.orgId(), "AI_RUN_SUCCEEDED", "AI_RUN", job.runId(),
						Map.of("runType", "STORIES", "stories", written.size(), "parts", parts));
				return null;
			});
		}
		catch (InvalidAiOutputException ex) {
			// The stored parts produced nothing usable, so the next try must ask the model again.
			write(job, () -> {
				inventory.clearParts(job.orgId(), job.documentId(), fingerprint);
				return null;
			});
			throw ex;
		}
	}

	/**
	 * A second look by the AI at what it wrote. It only adds warnings, so when it fails the stories are still saved.
	 */
	private void review(AiRunWorker.Job job, List<Module> modules, List<ObjectNode> written) {
		Map<String, RequirementDetail> known = new LinkedHashMap<>();
		modules.forEach(module -> module.requirements().forEach(item -> known.put(item.code(), item)));
		for (int from = 0; from < written.size(); from += PER_CHECK) {
			List<ObjectNode> batch = written.subList(from, Math.min(from + PER_CHECK, written.size()));
			List<ReviewedStory> reviewed = new ArrayList<>();
			Set<RequirementDetail> cited = new LinkedHashSet<>();
			for (int index = 0; index < batch.size(); index++) {
				ObjectNode story = batch.get(index);
				List<String> criteria = new ArrayList<>();
				story.path("acceptanceCriteria").forEach(item -> criteria.add(item.asString()));
				List<String> codes = new ArrayList<>();
				story.path("requirementIds").forEach(item -> {
					codes.add(item.asString());
					if (known.containsKey(item.asString())) {
						cited.add(known.get(item.asString()));
					}
				});
				reviewed.add(new ReviewedStory("S" + index, story.path("title").asString(""),
						story.path("iWant").asString(""), criteria, codes));
			}
			GeneratedResult checked;
			try {
				checked = ai.checkStories(new StoryCheckRequest(reviewed, cited.stream().limit(100).toList()));
			}
			catch (AiServiceException ex) {
				return;
			}
			if (checked == null) {
				return;
			}
			write(job, () -> {
				runs.addUsage(job.orgId(), job.runId(), checked.usage());
				return null;
			});
			for (JsonNode finding : checked.result().path("findings")) {
				String key = finding.path("key").asString("");
				for (int index = 0; index < batch.size(); index++) {
					if (key.equals("S" + index)) {
						ObjectNode story = batch.get(index);
						ArrayNode findings = story.has("findings") ? (ArrayNode) story.get("findings")
								: story.putArray("findings");
						findings.addObject()
							.put("kind", finding.path("kind").asString(""))
							.put("detail", finding.path("detail").asString(""));
					}
				}
			}
		}
	}

	/** Every constraint stays; long lists are cut shorter so one request fits a provider's limit. */
	static List<String> shortened(List<String> constraints) {
		if (constraints.stream().mapToInt(String::length).sum() <= CONSTRAINT_CHARS) {
			return constraints;
		}
		int width = Math.max(80, CONSTRAINT_CHARS / constraints.size());
		return constraints.stream().map(item -> item.length() <= width ? item : item.substring(0, width)).toList();
	}

	/** The newest titles that fit, so the list does not grow with every module written. */
	static List<String> latest(List<String> titles) {
		int from = titles.size();
		for (int size = 0; from > 0 && size + titles.get(from - 1).length() <= TITLE_CHARS; from--) {
			size += titles.get(from - 1).length();
		}
		return titles.subList(from, titles.size());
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
