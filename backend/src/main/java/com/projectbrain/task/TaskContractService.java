package com.projectbrain.task;

import java.util.ArrayList;
import java.util.List;
import java.util.Map;
import java.util.UUID;

import com.projectbrain.agent.api.AgentReader;
import com.projectbrain.audit.api.AuditLog;
import com.projectbrain.delivery.api.RepositoryReader;
import com.projectbrain.identity.api.CurrentUserProvider;
import com.projectbrain.knowledge.api.NoteLinks;
import com.projectbrain.organization.api.OrgTx;
import com.projectbrain.organization.api.Permission;
import com.projectbrain.project.api.ProjectLookup;
import com.projectbrain.project.api.ProjectStatus;
import com.projectbrain.requirement.api.StoryLinks;
import com.projectbrain.shared.web.ConflictException;
import com.projectbrain.shared.web.NotFoundException;
import com.projectbrain.shared.web.UnprocessableException;
import com.projectbrain.task.TaskContractController.ContractRequest;
import com.projectbrain.task.api.ContractInputs;
import com.projectbrain.task.api.TaskContract;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Propagation;
import org.springframework.transaction.annotation.Transactional;

/** A person owns each contract: saving one is their sign-off, so there is no separate approval. */
@Service
class TaskContractService {

	private static final List<String> ARCHITECTURE_SECTIONS = List.of("overview", "data-model", "api-design");

	/** The story limits, so copying a story never cuts anything. */
	private static final int MAX_CRITERIA = 20;

	private static final int MAX_CRITERION_CHARS = 1000;

	private static final String CODE_CHANGE = "CODE_CHANGE";

	private final OrgTx orgTx;

	private final TaskRepository tasks;

	private final TaskContractStore store;

	private final ProjectLookup projects;

	private final StoryLinks stories;

	private final NoteLinks notes;

	private final AgentReader agents;

	private final RepositoryReader repositories;

	private final CurrentUserProvider currentUser;

	private final AuditLog auditLog;

	TaskContractService(OrgTx orgTx, TaskRepository tasks, TaskContractStore store, ProjectLookup projects,
			StoryLinks stories, NoteLinks notes, AgentReader agents, RepositoryReader repositories,
			CurrentUserProvider currentUser, AuditLog auditLog) {
		this.orgTx = orgTx;
		this.tasks = tasks;
		this.store = store;
		this.projects = projects;
		this.stories = stories;
		this.notes = notes;
		this.agents = agents;
		this.repositories = repositories;
		this.currentUser = currentUser;
		this.auditLog = auditLog;
	}

	TaskContract current(UUID orgId, UUID taskId) {
		return orgTx.inOrg(orgId, Permission.VIEW, () -> {
			require(orgId, taskId);
			return store.current(orgId, taskId)
				.orElseThrow(() -> new NotFoundException("This task has no contract yet."));
		});
	}

	List<TaskContract> versions(UUID orgId, UUID taskId) {
		return orgTx.inOrg(orgId, Permission.VIEW, () -> {
			require(orgId, taskId);
			return store.versions(orgId, taskId);
		});
	}

	TaskContract save(UUID orgId, UUID taskId, ContractRequest request) {
		UUID actor = currentUser.get().id();
		return orgTx.inOrg(orgId, Permission.EDIT_TASKS, () -> {
			Task task = tasks.lockByOrganizationIdAndId(orgId, taskId)
				.orElseThrow(() -> new NotFoundException("Task not found."));
			if (projects.requireStatus(orgId, task.getProjectId()) == ProjectStatus.ARCHIVED) {
				throw new ConflictException("The project is archived.");
			}
			ContractInputs inputs = request.inputs() == null ? new ContractInputs(null, null, null, null)
					: request.inputs();
			if (!ARCHITECTURE_SECTIONS.containsAll(inputs.architectureSections())) {
				throw new UnprocessableException("Architecture sections are overview, data-model and api-design.");
			}
			if (!stories.allApproved(orgId, task.getProjectId(), inputs.storyIds())) {
				throw new UnprocessableException("Link only approved stories of this project.");
			}
			if (!notes.allInProject(orgId, task.getProjectId(), inputs.noteIds())) {
				throw new UnprocessableException("Link only notes of this project.");
			}
			if (CODE_CHANGE.equals(request.outputKind())
					&& repositories.find(orgId, task.getProjectId()).isEmpty()) {
				throw new UnprocessableException(
						"Link a GitHub repository to this project before choosing Code change.");
			}
			return add(orgId, task.getProjectId(), taskId, request.goal().strip(),
					request.acceptanceCriteria().stream().map(String::strip).toList(), inputs, request.outputKind(),
					actor, "EDITOR");
		});
	}

	/** Version 1 for a task made from an approved story, copied from the story. */
	@Transactional(propagation = Propagation.MANDATORY)
	void createFromStory(UUID orgId, UUID projectId, UUID taskId, UUID jobRoleId, UUID storyId, String title,
			List<String> acceptanceCriteria, boolean hasApprovedArchitecture) {
		List<String> criteria = acceptanceCriteria.stream()
			.map(String::strip)
			.filter(criterion -> !criterion.isEmpty())
			.map(criterion -> criterion.length() <= MAX_CRITERION_CHARS ? criterion
					: criterion.substring(0, MAX_CRITERION_CHARS))
			.limit(MAX_CRITERIA)
			.toList();
		if (criteria.isEmpty()) {
			return;
		}
		ContractInputs inputs = new ContractInputs(List.of(storyId),
				hasApprovedArchitecture ? ARCHITECTURE_SECTIONS : List.of(), List.of(), List.of());
		// The output of the agent that works for this role, standard agents first. With a linked repository, an agent
		// that can open pull requests delivers one.
		boolean linked = repositories.find(orgId, projectId).isPresent();
		String outputKind = agents.activeForJobRole(orgId, jobRoleId)
			.stream()
			.findFirst()
			.map(agent -> linked && agent.outputKinds().contains(CODE_CHANGE) ? CODE_CHANGE : agent.outputKind())
			.orElse("DOCUMENT");
		add(orgId, projectId, taskId, title.strip(), criteria, inputs, outputKind, currentUser.get().id(), "STORY");
	}

	private TaskContract add(UUID orgId, UUID projectId, UUID taskId, String goal, List<String> criteria,
			ContractInputs inputs, String outputKind, UUID actor, String source) {
		TaskContract saved = store.add(orgId, projectId, taskId, goal, criteria, inputs, outputKind,
				checks(outputKind), actor);
		auditLog.record(orgId, "TASK_CONTRACT_SAVED", "TASK", taskId,
				Map.of("version", saved.version(), "outputKind", outputKind, "source", source));
		return saved;
	}

	/** Every check that applies. Nothing is run, so they are checks on the written result. */
	private static List<String> checks(String outputKind) {
		if (CODE_CHANGE.equals(outputKind)) {
			// A pull request is checked by its own tests in the worker, and by the reviewer.
			return List.of();
		}
		List<String> checks = new ArrayList<>(
				List.of("CRITERIA_ANSWERED", "SCHEMA_VALID", "REQUIRED_SECTIONS", "SIZE_LIMITS"));
		if ("DRAFT_CODE".equals(outputKind)) {
			checks.add("SAFE_PATHS");
		}
		return checks;
	}

	private void require(UUID orgId, UUID taskId) {
		tasks.findByOrganizationIdAndId(orgId, taskId)
			.orElseThrow(() -> new NotFoundException("Task not found."));
	}

}
