package com.projectbrain.delivery;

import java.util.Map;
import java.util.Optional;
import java.util.UUID;

import com.projectbrain.audit.api.AuditLog;
import com.projectbrain.delivery.GitHubAppTokens.InstallationToken;
import com.projectbrain.delivery.GitHubClient.RepoInfo;
import com.projectbrain.delivery.RepositoryController.LinkRequest;
import com.projectbrain.delivery.RepositoryController.RecheckRequest;
import com.projectbrain.delivery.RepositoryController.RepositoryView;
import com.projectbrain.delivery.RepositoryStore.Linked;
import com.projectbrain.identity.api.CurrentUserProvider;
import com.projectbrain.organization.api.OrgTx;
import com.projectbrain.organization.api.Permission;
import com.projectbrain.project.api.ProjectLookup;
import com.projectbrain.shared.web.ConflictException;
import com.projectbrain.shared.web.NotFoundException;
import com.projectbrain.shared.web.ServiceUnavailableException;
import com.projectbrain.shared.web.UnprocessableException;
import com.projectbrain.plans.api.PlanLimits;
import com.projectbrain.plans.api.PlanLimits.Limit;
import org.springframework.stereotype.Service;

/** Links a project to one private GitHub repository through the Project Brain GitHub App. */
@Service
class RepositoryService {

	private static final String ENTITY_TYPE = "PROJECT";

	private static final String CANNOT_SEE = "The Project Brain GitHub app cannot see that repository. Install it on the repository first.";

	private static final Map<String, String> READ_METADATA = Map.of("metadata", "read");

	private final OrgTx orgTx;

	private final RepositoryStore store;

	private final ProjectLookup projects;

	private final GitHubAppTokens tokens;

	private final GitHubClient github;

	private final GitHubProperties properties;

	private final CurrentUserProvider currentUser;

	private final AuditLog auditLog;

	private final PlanLimits limits;

	RepositoryService(OrgTx orgTx, RepositoryStore store, ProjectLookup projects, GitHubAppTokens tokens,
			GitHubClient github, GitHubProperties properties, CurrentUserProvider currentUser, AuditLog auditLog,
			PlanLimits limits) {
		this.limits = limits;
		this.orgTx = orgTx;
		this.store = store;
		this.projects = projects;
		this.tokens = tokens;
		this.github = github;
		this.properties = properties;
		this.currentUser = currentUser;
		this.auditLog = auditLog;
	}

	RepositoryView get(UUID orgId, UUID projectId) {
		return orgTx.inOrg(orgId, Permission.VIEW, () -> {
			projects.requireStatus(orgId, projectId);
			return view(store.findLinked(orgId, projectId));
		});
	}

	RepositoryView link(UUID orgId, UUID projectId, LinkRequest request) {
		UUID actor = currentUser.get().id();
		orgTx.inOrg(orgId, Permission.MANAGE_PROJECTS, () -> projects.requireStatus(orgId, projectId));
		requireConfigured();
		RepoInfo info = lookUp(request.installationId(), request.owner(), request.name());
		return orgTx.inOrg(orgId, Permission.MANAGE_PROJECTS, () -> {
			projects.requireStatus(orgId, projectId);
			requireOwnInstallation(request.installationId());
			if (store.findLinked(orgId, projectId).isEmpty()) {
				limits.require(orgId, Limit.INTEGRATIONS);
			}
			store.save(orgId, projectId, request.owner(), request.name(), info.id(), request.installationId(),
					info.defaultBranch(), actor);
			auditLog.record(orgId, "REPOSITORY_LINKED", ENTITY_TYPE, projectId,
					Map.of("owner", request.owner(), "name", request.name()));
			return view(store.findLinked(orgId, projectId));
		});
	}

	RepositoryView recheck(UUID orgId, UUID projectId, RecheckRequest request) {
		Linked current = orgTx.inOrg(orgId, Permission.MANAGE_PROJECTS, () -> {
			projects.requireStatus(orgId, projectId);
			return store.findLinked(orgId, projectId)
				.orElseThrow(() -> new NotFoundException("This project has no linked repository."));
		});
		requireConfigured();
		String owner = request.owner() == null ? current.repository().owner() : request.owner();
		String name = request.name() == null ? current.repository().name() : request.name();
		long installationId = request.installationId() == null ? current.repository().installationId()
				: request.installationId();
		RepoInfo info = lookUp(installationId, owner, name);
		if (info.id() != current.repository().repoId()) {
			throw new UnprocessableException("That is a different repository. Unlink this one and link the new one.");
		}
		return orgTx.inOrg(orgId, Permission.MANAGE_PROJECTS, () -> {
			requireOwnInstallation(installationId);
			store.update(orgId, projectId, owner, name, installationId, info.defaultBranch());
			auditLog.record(orgId, "REPOSITORY_RECHECKED", ENTITY_TYPE, projectId, Map.of("owner", owner, "name", name));
			return view(store.findLinked(orgId, projectId));
		});
	}

	void unlink(UUID orgId, UUID projectId) {
		orgTx.inOrg(orgId, Permission.MANAGE_PROJECTS, () -> {
			projects.requireStatus(orgId, projectId);
			Linked current = store.findLinked(orgId, projectId)
				.orElseThrow(() -> new NotFoundException("This project has no linked repository."));
			if (store.hasActiveCodingRun(orgId, projectId)) {
				throw new ConflictException("A coding agent is running on this project. Wait for it to finish.");
			}
			store.delete(orgId, projectId);
			auditLog.record(orgId, "REPOSITORY_UNLINKED", ENTITY_TYPE, projectId,
					Map.of("owner", current.repository().owner(), "name", current.repository().name()));
			return null;
		});
	}

	/** Must run inside the organization's transaction. */
	private void requireOwnInstallation(long installationId) {
		if (!store.claimInstallation(installationId)) {
			throw new UnprocessableException("That GitHub app installation is already linked to another organization.");
		}
	}

	private RepoInfo lookUp(long installationId, String owner, String name) {
		RepoInfo info;
		try {
			InstallationToken token = tokens.installationTokenForName(installationId, name, READ_METADATA);
			info = github.repo(token, owner, name);
		}
		catch (GitHubException ex) {
			if (ex.code().equals("UNAVAILABLE")) {
				throw new ServiceUnavailableException("GitHub did not answer. Try again in a moment.");
			}
			throw new UnprocessableException(CANNOT_SEE);
		}
		if (!info.isPrivate()) {
			throw new UnprocessableException("Link a private repository.");
		}
		return info;
	}

	private void requireConfigured() {
		if (!properties.configured()) {
			throw new ServiceUnavailableException("GitHub is not set up on this server.");
		}
	}

	private RepositoryView view(Optional<Linked> linked) {
		String installUrl = properties.appSlug() == null || properties.appSlug().isBlank() ? null
				: "https://github.com/apps/" + properties.appSlug() + "/installations/new";
		return linked.map(l -> new RepositoryView(properties.configured(), true, l.repository().owner(),
				l.repository().name(), l.repository().defaultBranch(), l.linkedAt(), installUrl))
			.orElseGet(() -> new RepositoryView(properties.configured(), false, null, null, null, null, installUrl));
	}

}
