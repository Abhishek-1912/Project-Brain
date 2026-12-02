package com.projectbrain.portal;

import java.util.ArrayList;
import java.util.LinkedHashMap;
import java.util.LinkedHashSet;
import java.util.List;
import java.util.Map;
import java.util.UUID;
import java.util.function.Function;
import java.util.stream.Collectors;

import com.projectbrain.audit.api.AuditLog;
import com.projectbrain.crm.api.ClientDirectory;
import com.projectbrain.crm.api.ClientDirectory.ClientRef;
import com.projectbrain.identity.api.CurrentUserProvider;
import com.projectbrain.organization.api.OrgTx;
import com.projectbrain.organization.api.Permission;
import com.projectbrain.portal.PortalViews.ScopeVersionView;
import com.projectbrain.portal.ScopeVersionStore.Locked;
import com.projectbrain.project.api.ProjectLookup;
import com.projectbrain.requirement.api.RequirementReader;
import com.projectbrain.requirement.api.RequirementReader.StorySummary;
import com.projectbrain.shared.web.ConflictException;
import com.projectbrain.shared.web.ForbiddenException;
import com.projectbrain.shared.web.NotFoundException;
import com.projectbrain.shared.web.UnprocessableException;
import com.projectbrain.team.api.JobRoleLookup;
import com.projectbrain.team.api.ProjectTeamLookup;
import com.projectbrain.plans.api.OrganizationAccess;
import org.springframework.jdbc.core.simple.JdbcClient;
import org.springframework.stereotype.Service;
import tools.jackson.databind.json.JsonMapper;

/**
 * Scope versions: a frozen copy of chosen approved stories plus a summary, sent by the project's Project Manager (or
 * the Owner when nobody holds that role) and decided by a client contact in the portal.
 */
@Service
class ScopeVersionService {

	static final String STALE = "This scope changed. Reload to see the latest version.";

	private static final String PROJECT_MANAGER = "Project Manager";

	private static final JsonMapper JSON = JsonMapper.builder().build();

	private final ScopeVersionStore store;

	private final PortalReadStore reads;

	private final PortalAccessStore access;

	private final ClientDirectory clients;

	private final RequirementReader requirements;

	private final JobRoleLookup jobRoles;

	private final ProjectTeamLookup team;

	private final ProjectLookup projects;

	private final OrgTx orgTx;

	private final PortalTx portalTx;

	private final CurrentUserProvider currentUser;

	private final AuditLog auditLog;

	private final JdbcClient jdbc;

	private final OrganizationAccess orgAccess;

	ScopeVersionService(ScopeVersionStore store, PortalReadStore reads, PortalAccessStore access,
			ClientDirectory clients, RequirementReader requirements, JobRoleLookup jobRoles, ProjectTeamLookup team,
			ProjectLookup projects, OrgTx orgTx, PortalTx portalTx, CurrentUserProvider currentUser,
			AuditLog auditLog, JdbcClient jdbc, OrganizationAccess orgAccess) {
		this.store = store;
		this.reads = reads;
		this.access = access;
		this.clients = clients;
		this.requirements = requirements;
		this.jobRoles = jobRoles;
		this.team = team;
		this.projects = projects;
		this.orgTx = orgTx;
		this.portalTx = portalTx;
		this.currentUser = currentUser;
		this.auditLog = auditLog;
		this.jdbc = jdbc;
		this.orgAccess = orgAccess;
	}

	ScopeVersionList list(UUID orgId, UUID projectId) {
		return orgTx.inOrg(orgId, Permission.VIEW, () -> {
			projects.requireStatus(orgId, projectId);
			boolean portalAccess = clients.clientOfProject(orgId, projectId)
				.map(client -> access.anyClientUser(orgId, client.id()))
				.orElse(false);
			return new ScopeVersionList(reads.scopeVersions(projectId), portalAccess);
		});
	}

	/** The project's approved stories, including converted ones, for choosing what goes into a scope version. */
	List<StoryChoice> stories(UUID orgId, UUID projectId) {
		return orgTx.inOrg(orgId, Permission.VIEW, () -> {
			projects.requireStatus(orgId, projectId);
			return requirements.approvedStories(orgId, projectId)
				.stream()
				.map(s -> new StoryChoice(s.id(), s.title(), s.priority(), s.status()))
				.toList();
		});
	}

	ScopeVersionView send(UUID orgId, UUID projectId, String summary, List<UUID> storyIds) {
		UUID actor = currentUser.get().id();
		return orgTx.inOrg(orgId, Permission.VIEW, () -> {
			orgAccess.requireWritable(orgId);
			projects.requireStatus(orgId, projectId);
			requireSender(orgId, projectId, actor);
			ClientRef client = clients.clientOfProject(orgId, projectId)
				.filter(ClientRef::active)
				.orElseThrow(() -> new ConflictException("Link this project to a client first."));
			String stories = frozenStories(orgId, projectId, storyIds);
			store.withdrawOpen(orgId, projectId, actor)
				.ifPresent(old -> audit(orgId, "SCOPE_VERSION_WITHDRAWN", old, projectId, Map.of()));
			UUID id = UUID.randomUUID();
			int number = store.nextNumber(orgId, projectId);
			store.insert(orgId, id, client.id(), projectId, number, summary.strip(), stories, actor);
			audit(orgId, "SCOPE_VERSION_SENT", id, projectId,
					Map.of("number", number, "storyCount", new LinkedHashSet<>(storyIds).size()));
			return store.find(orgId, id).orElseThrow();
		});
	}

	ScopeVersionView withdraw(UUID orgId, UUID versionId) {
		UUID actor = currentUser.get().id();
		return orgTx.inOrg(orgId, Permission.VIEW, () -> {
			orgAccess.requireWritable(orgId);
			Locked version = store.lock(orgId, versionId)
				.orElseThrow(() -> new NotFoundException("Scope version not found."));
			requireSender(orgId, version.projectId(), actor);
			if (!"SENT".equals(version.status())) {
				throw new ConflictException("Only an open scope version can be withdrawn.");
			}
			store.withdraw(orgId, versionId, actor);
			audit(orgId, "SCOPE_VERSION_WITHDRAWN", versionId, version.projectId(), Map.of());
			return store.find(orgId, versionId).orElseThrow();
		});
	}

	/** A client contact's decision. The contact must name the version number they saw. */
	ScopeVersionView decide(UUID clientId, UUID versionId, boolean approve, int number, String comment) {
		String note = comment == null ? null : comment.strip();
		if (!approve && (note == null || note.isEmpty())) {
			throw new UnprocessableException("Say what needs to change.");
		}
		return portalTx.inClient(clientId, () -> {
			orgAccess.requirePortalWritable();
			String result = jdbc.sql("SELECT brain.portal_decide_scope(:id, :number, :approve, :comment)")
				.param("id", versionId)
				.param("number", number)
				.param("approve", approve)
				.param("comment", note)
				.query(String.class)
				.single();
			switch (result) {
				case "OK" -> {
				}
				case "STALE" -> throw new ConflictException(STALE);
				default -> throw new NotFoundException("Not found.");
			}
			return jdbc.sql("""
					SELECT id, number, summary, stories::text AS stories, status, sent_at, decided_by_name, decided_at,
					    decision_comment
					FROM brain.scope_versions WHERE id = :id
					""")
				.param("id", versionId)
				.query((row, n) -> PortalReadStore.scope(row))
				.single();
		});
	}

	record StoryChoice(UUID id, String title, String priority, String status) {
	}

	record ScopeVersionList(List<ScopeVersionView> versions, boolean hasPortalAccess) {
	}

	private void requireSender(UUID orgId, UUID projectId, UUID actor) {
		UUID role = jobRoles.findActiveByName(orgId, PROJECT_MANAGER)
			.orElseThrow(() -> new ConflictException("Add a Project Manager job role to the organization first."));
		if (!team.approvers(orgId, projectId, role, null, true).userIds().contains(actor)) {
			throw new ForbiddenException("Only the project's Project Manager can send scope.");
		}
	}

	/** Copies the chosen approved stories, in the order given, as they are now. */
	private String frozenStories(UUID orgId, UUID projectId, List<UUID> storyIds) {
		Map<UUID, StorySummary> approved = requirements.approvedStories(orgId, projectId)
			.stream()
			.collect(Collectors.toMap(StorySummary::id, Function.identity(), (a, b) -> a, LinkedHashMap::new));
		LinkedHashSet<UUID> wanted = new LinkedHashSet<>(storyIds);
		if (wanted.isEmpty() || !approved.keySet().containsAll(wanted)) {
			throw new UnprocessableException("Choose at least one approved story.");
		}
		List<Map<String, Object>> copies = new ArrayList<>();
		for (UUID id : wanted) {
			StorySummary story = approved.get(id);
			Map<String, Object> copy = new LinkedHashMap<>();
			copy.put("id", story.id().toString());
			copy.put("title", story.title());
			copy.put("asA", story.asA());
			copy.put("iWant", story.iWant());
			copy.put("soThat", story.soThat());
			copy.put("acceptanceCriteria", story.acceptanceCriteria());
			copy.put("priority", story.priority());
			copies.add(copy);
		}
		return JSON.writeValueAsString(copies);
	}

	private void audit(UUID orgId, String action, UUID versionId, UUID projectId, Map<String, Object> extra) {
		Map<String, Object> metadata = new LinkedHashMap<>(extra);
		metadata.put("projectId", projectId.toString());
		auditLog.record(orgId, action, "SCOPE_VERSION", versionId, metadata);
	}

}
