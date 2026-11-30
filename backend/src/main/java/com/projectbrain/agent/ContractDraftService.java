package com.projectbrain.agent;

import java.util.List;
import java.util.UUID;

import com.projectbrain.agent.AgentAiClient.ContractDraft;
import com.projectbrain.agent.AgentAiClient.DraftRequest;
import com.projectbrain.agent.AgentAiClient.DraftStory;
import com.projectbrain.agent.AgentAiClient.DraftTask;
import com.projectbrain.agent.api.ModelInfo;
import com.projectbrain.agent.api.SpendGuard;
import com.projectbrain.identity.api.CurrentUserProvider;
import com.projectbrain.organization.api.OrgTx;
import com.projectbrain.organization.api.Permission;
import com.projectbrain.project.api.ProjectLookup;
import com.projectbrain.project.api.ProjectStatus;
import com.projectbrain.requirement.api.RequirementReader;
import com.projectbrain.shared.web.ConflictException;
import com.projectbrain.shared.web.NotFoundException;
import com.projectbrain.shared.web.ServiceUnavailableException;
import com.projectbrain.task.api.ContractInputs;
import com.projectbrain.task.api.TaskContract;
import com.projectbrain.task.api.TaskRunAccess;
import com.projectbrain.task.api.TaskRunAccess.RunnableTask;
import com.projectbrain.team.api.JobRoleLookup;
import org.springframework.stereotype.Service;

/**
 * Suggests a contract with one cheap model call. Nothing is saved until a person edits it and presses Save. No
 * transaction is held during the call.
 */
@Service
class ContractDraftService {

	private static final int MAX_TITLE = 200;

	private static final int MAX_DESCRIPTION = 10_000;

	private final OrgTx orgTx;

	private final AgentRunStore runs;

	private final AgentStore agents;

	private final TaskRunAccess tasks;

	private final ProjectLookup projects;

	private final JobRoleLookup jobRoles;

	private final RequirementReader requirements;

	private final StandardAgents standardAgents;

	private final SpendGuard spend;

	private final AgentAiClient ai;

	private final CurrentUserProvider currentUser;

	ContractDraftService(OrgTx orgTx, AgentRunStore runs, AgentStore agents, TaskRunAccess tasks,
			ProjectLookup projects, JobRoleLookup jobRoles, RequirementReader requirements,
			StandardAgents standardAgents, SpendGuard spend, AgentAiClient ai, CurrentUserProvider currentUser) {
		this.orgTx = orgTx;
		this.runs = runs;
		this.agents = agents;
		this.tasks = tasks;
		this.projects = projects;
		this.jobRoles = jobRoles;
		this.requirements = requirements;
		this.standardAgents = standardAgents;
		this.spend = spend;
		this.ai = ai;
		this.currentUser = currentUser;
	}

	Suggestion draft(UUID orgId, UUID taskId) {
		UUID actor = currentUser.get().id();
		UUID runId = UUID.randomUUID();
		ModelInfo model = standardAgents.defaultModel(ModelInfo.Tier.CHEAP);
		Prepared prepared = orgTx.inOrg(orgId, Permission.EDIT_TASKS, () -> {
			RunnableTask task = tasks.find(orgId, taskId)
				.orElseThrow(() -> new NotFoundException("Task not found."));
			if (projects.requireStatus(orgId, task.projectId()) == ProjectStatus.ARCHIVED) {
				throw new ConflictException("The project is archived.");
			}
			if (task.jobRoleId() == null) {
				throw new ConflictException("Set a responsible job role first.");
			}
			spend.requireAvailable(orgId);
			String role = jobRoles.name(orgId, task.jobRoleId());
			// What the role's agents can produce, standard agents first. Without an agent, anything.
			List<String> kinds = agents.activeForJobRole(orgId, task.jobRoleId())
				.stream()
				.map(agent -> agents.version(orgId, agent.currentVersionId()).orElseThrow().outputKind())
				.distinct()
				.toList();
			runs.insertDraft(runId, orgId, task.projectId(), taskId, actor, model.provider(), model.model());
			return new Prepared(task, role,
					kinds.isEmpty() ? List.of(TaskContract.OUTPUT_KIND_PATTERN.split("\\|")) : kinds);
		});
		RunnableTask task = prepared.task();
		try {
			List<UUID> storyIds = task.sourceStoryId() == null ? List.of() : List.of(task.sourceStoryId());
			List<DraftStory> stories = requirements.approvedStories(orgId, task.projectId())
				.stream()
				.filter(story -> storyIds.contains(story.id()))
				.map(story -> new DraftStory(story.title(), story.acceptanceCriteria()))
				.toList();
			boolean architecture = requirements.currentArchitectureMarkdown(orgId, task.projectId()).isPresent();
			ContractDraft draft = ai.draftContract(new DraftRequest(model.provider(), model.model(),
					new DraftTask(cut(task.title(), MAX_TITLE), cut(task.description(), MAX_DESCRIPTION)),
					prepared.jobRole(), prepared.outputKinds(), stories));
			finish(orgId, runId, actor, null, draft.usage());
			ContractInputs inputs = new ContractInputs(stories.isEmpty() ? List.of() : storyIds,
					architecture ? List.of("overview", "data-model", "api-design") : List.of(), List.of(),
					draft.searches());
			return new Suggestion(draft.goal(), draft.acceptanceCriteria(), inputs, draft.outputKind());
		}
		catch (AgentAiException ex) {
			finish(orgId, runId, actor, ex.code(), ex.usage());
			throw new ServiceUnavailableException("The AI service could not draft a contract. Try again shortly.");
		}
		catch (RuntimeException ex) {
			finish(orgId, runId, actor, "INTERNAL_ERROR", null);
			throw ex;
		}
	}

	private void finish(UUID orgId, UUID runId, UUID actor, String errorCode, AgentAiClient.Usage usage) {
		// Recorded even if the person lost access meanwhile, because the call was paid for.
		orgTx.withOrgContext(actor, orgId, () -> {
			runs.finishDraft(orgId, runId, errorCode, usage);
			return null;
		});
	}

	private static String cut(String value, int length) {
		if (value == null) {
			return "";
		}
		return value.length() <= length ? value : value.substring(0, length);
	}

	private record Prepared(RunnableTask task, String jobRole, List<String> outputKinds) {
	}

	/** Shaped like what the contract editor saves. */
	record Suggestion(String goal, List<String> acceptanceCriteria, ContractInputs inputs, String outputKind) {
	}

}
