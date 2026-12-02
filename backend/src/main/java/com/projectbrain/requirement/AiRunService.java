package com.projectbrain.requirement;

import java.util.List;
import java.util.Map;
import java.util.Optional;
import java.util.UUID;

import com.projectbrain.agent.api.SpendGuard;
import com.projectbrain.audit.api.AuditLog;
import com.projectbrain.identity.api.CurrentUserProvider;
import com.projectbrain.organization.api.OrgTx;
import com.projectbrain.organization.api.Permission;
import com.projectbrain.project.api.ProjectLookup;
import com.projectbrain.project.api.ProjectStatus;
import com.projectbrain.requirement.AiRunStore.RunView;
import com.projectbrain.shared.web.ConflictException;
import com.projectbrain.shared.web.NotFoundException;
import com.projectbrain.shared.web.ServiceUnavailableException;
import com.projectbrain.shared.web.UnprocessableException;
import com.projectbrain.team.api.JobRoleLookup;
import org.springframework.jdbc.core.simple.JdbcClient;
import org.springframework.stereotype.Service;

@Service
class AiRunService {

	private static final String ARCHITECT_ROLE = "Architect";

	private final OrgTx orgTx;

	private final JdbcClient jdbc;

	private final AiRunStore store;

	private final AiRunWorker worker;

	private final ProjectLookup projects;

	private final CurrentUserProvider currentUser;

	private final AuditLog auditLog;

	private final AnalysisService analyses;

	private final StoryService stories;

	private final ArchitectureInputService architectureInputs;

	private final ArchitectureVersionStore versions;

	private final JobRoleLookup jobRoles;

	private final SpendGuard spend;

	private final RunInputs inputs;

	private final Pipeline pipeline;

	AiRunService(OrgTx orgTx, JdbcClient jdbc, AiRunStore store, AiRunWorker worker, ProjectLookup projects,
			CurrentUserProvider currentUser, AuditLog auditLog, AnalysisService analyses, StoryService stories,
			ArchitectureInputService architectureInputs, ArchitectureVersionStore versions, JobRoleLookup jobRoles,
			SpendGuard spend, RunInputs inputs, Pipeline pipeline) {
		this.pipeline = pipeline;
		this.inputs = inputs;
		this.spend = spend;
		this.orgTx = orgTx;
		this.jdbc = jdbc;
		this.store = store;
		this.worker = worker;
		this.projects = projects;
		this.currentUser = currentUser;
		this.auditLog = auditLog;
		this.analyses = analyses;
		this.stories = stories;
		this.architectureInputs = architectureInputs;
		this.versions = versions;
		this.jobRoles = jobRoles;
	}

	RunAccepted startAnalysis(UUID orgId, UUID documentId, boolean fresh) {
		return start(orgId, documentId, "ANALYSIS", fresh, List.of());
	}

	RunAccepted startArchitecture(UUID orgId, UUID projectId) {
		UUID actor = currentUser.get().id();
		UUID runId = UUID.randomUUID();
		UUID approverRole = orgTx.inOrg(orgId, Permission.MANAGE_PROJECTS, () -> {
			versions.lockProject(projectId);
			if (projects.requireStatus(orgId, projectId) == ProjectStatus.ARCHIVED) {
				throw new ConflictException("The project is archived.");
			}
			spend.requireAvailable(orgId);
			ArchitectureInput input = architectureInputs.load(orgId, projectId);
			if (!store.insertArchitecture(runId, orgId, projectId, actor, input.fingerprint())) {
				throw new ConflictException("An architecture is already being generated for this project.");
			}
			versions.copyReusableSteps(orgId, projectId, runId, input.fingerprint());
			auditLog.record(orgId, "AI_RUN_STARTED", "AI_RUN", runId,
					Map.of("runType", "ARCHITECTURE", "projectId", projectId.toString()));
			return jobRoles.findActiveByName(orgId, ARCHITECT_ROLE).orElse(null);
		});
		if (!worker.submit(new AiRunWorker.Job(runId, orgId, projectId, null, actor, "ARCHITECTURE", approverRole))) {
			throw new ServiceUnavailableException("Too many AI runs are waiting. Try again shortly.");
		}
		return new RunAccepted(runId);
	}

	RunAccepted startStories(UUID orgId, UUID documentId, boolean fresh) {
		return start(orgId, documentId, "STORIES", fresh, List.of());
	}

	/** Writes again only the picked stories. Everything else stays as it is. */
	RunAccepted regenerateStories(UUID orgId, UUID documentId, List<UUID> storyIds) {
		if (storyIds == null || storyIds.isEmpty() || storyIds.size() > 50) {
			throw new UnprocessableException("Pick between 1 and 50 stories to regenerate.");
		}
		return start(orgId, documentId, "STORIES", true, storyIds);
	}

	RunAccepted startRequirements(UUID orgId, UUID documentId, boolean fresh) {
		return start(orgId, documentId, "REQUIREMENTS", fresh, List.of());
	}

	/** Unless {@code fresh}, a run whose inputs have not changed is answered with the earlier one and calls no model. */
	private RunAccepted start(UUID orgId, UUID documentId, String runType, boolean fresh, List<UUID> selection) {
		UUID actor = currentUser.get().id();
		UUID runId = UUID.randomUUID();
		// The worker starts only after this transaction commits, so it can always see the run.
		Started started = orgTx.inOrg(orgId, Permission.MANAGE_PROJECTS, () -> {
			UUID project = documentProject(orgId, documentId);
			if (projects.requireStatus(orgId, project) == ProjectStatus.ARCHIVED) {
				throw new ConflictException("The project is archived.");
			}
			if (!fresh) {
				String fingerprint = switch (runType) {
					case "REQUIREMENTS" -> inputs.requirements(orgId, documentId);
					case "STORIES" -> inputs.stories(orgId, documentId);
					default -> inputs.analysis(orgId, documentId);
				};
				Optional<UUID> earlier = store.reusable(orgId, documentId, runType, fingerprint);
				if (earlier.isPresent()) {
					pipeline.requireReady(orgId, documentId, runType);
					return new Started(project, earlier.get());
				}
			}
			spend.requireAvailable(orgId);
			pipeline.requireReady(orgId, documentId, runType);
			if (!store.insert(runId, orgId, project, documentId, runType, actor)) {
				throw new ConflictException("An AI run is already active for this document.");
			}
			if (!selection.isEmpty()) {
				stories.select(orgId, documentId, runId, selection);
			}
			auditLog.record(orgId, "AI_RUN_STARTED", "AI_RUN", runId,
					Map.of("runType", runType, "documentId", documentId.toString()));
			return new Started(project, null);
		});
		if (started.reused() != null) {
			return new RunAccepted(started.reused(), true);
		}
		UUID projectId = started.projectId();
		if (!worker.submit(new AiRunWorker.Job(runId, orgId, projectId, documentId, actor, runType))) {
			throw new ServiceUnavailableException("Too many AI runs are waiting. Try again shortly.");
		}
		return new RunAccepted(runId);
	}

	Pipeline.View pipeline(UUID orgId, UUID documentId) {
		return orgTx.inOrg(orgId, Permission.VIEW, () -> {
			analyses.requireDocument(orgId, documentId);
			return pipeline.view(orgId, documentId);
		});
	}

	RunView get(UUID orgId, UUID runId) {
		return orgTx.inOrg(orgId, Permission.VIEW,
				() -> store.find(orgId, runId).orElseThrow(() -> new NotFoundException("AI run not found.")));
	}

	private UUID documentProject(UUID orgId, UUID documentId) {
		return jdbc.sql("""
				SELECT project_id FROM brain.requirement_documents
				WHERE organization_id = :orgId AND id = :id
				""")
			.param("orgId", orgId)
			.param("id", documentId)
			.query(UUID.class)
			.optional()
			.orElseThrow(() -> new NotFoundException("Requirement document not found."));
	}

	private record Started(UUID projectId, UUID reused) {
	}

	/** reused is true when nothing changed, so runId is the earlier run and no model was called. */
	record RunAccepted(UUID runId, boolean reused) {

		RunAccepted(UUID runId) {
			this(runId, false);
		}

	}

}
