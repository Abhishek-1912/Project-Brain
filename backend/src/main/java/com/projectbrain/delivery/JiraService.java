package com.projectbrain.delivery;

import java.util.Map;
import java.util.Optional;
import java.util.Set;
import java.util.UUID;

import com.projectbrain.audit.api.AuditLog;
import com.projectbrain.delivery.JiraClient.Credentials;
import com.projectbrain.delivery.JiraClient.Issue;
import com.projectbrain.delivery.JiraController.ConnectRequest;
import com.projectbrain.delivery.JiraController.ConnectionView;
import com.projectbrain.delivery.JiraController.ImportResult;
import com.projectbrain.delivery.JiraController.ProjectLinkView;
import com.projectbrain.delivery.JiraController.TaskJiraView;
import com.projectbrain.delivery.api.PullRequestReader.TaskPullRequest;
import com.projectbrain.identity.api.CurrentUserProvider;
import com.projectbrain.organization.api.OrgTx;
import com.projectbrain.organization.api.Permission;
import com.projectbrain.project.api.ProjectLookup;
import com.projectbrain.shared.web.NotFoundException;
import com.projectbrain.shared.web.ServiceUnavailableException;
import com.projectbrain.shared.web.UnprocessableException;
import com.projectbrain.task.api.TaskJira;
import com.projectbrain.task.api.TaskRunAccess;
import com.projectbrain.plans.api.PlanLimits;
import com.projectbrain.plans.api.PlanLimits.Limit;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.beans.factory.annotation.Value;
import org.springframework.stereotype.Service;

/**
 * Jira for one organization: a connection with an encrypted API token, one Jira project per Project Brain project,
 * ticket import, and telling the ticket about the pull request and the Done. Jira failures never block Project Brain.
 */
@Service
class JiraService {

	private static final Logger log = LoggerFactory.getLogger(JiraService.class);

	private static final UUID NO_PERSON = new UUID(0, 0);

	static final String NO_DONE = "Jira has no Done transition here, so a comment was added instead.";

	private final OrgTx orgTx;

	private final JiraStore store;

	private final JiraClient jira;

	private final TokenCipher cipher;

	private final ProjectLookup projects;

	private final TaskJira tasks;

	private final TaskRunAccess taskAccess;

	private final PullRequestStore pullRequests;

	private final CurrentUserProvider currentUser;

	private final AuditLog auditLog;

	private final PlanLimits limits;

	JiraService(OrgTx orgTx, JiraStore store, JiraClient jira, ProjectLookup projects, TaskJira tasks,
			TaskRunAccess taskAccess, PullRequestStore pullRequests, CurrentUserProvider currentUser, AuditLog auditLog,
			@Value("${projectbrain.jira.token-key:}") String tokenKey, PlanLimits limits) {
		this.limits = limits;
		this.orgTx = orgTx;
		this.store = store;
		this.jira = jira;
		this.cipher = new TokenCipher(tokenKey);
		this.projects = projects;
		this.tasks = tasks;
		this.taskAccess = taskAccess;
		this.pullRequests = pullRequests;
		this.currentUser = currentUser;
		this.auditLog = auditLog;
	}

	ConnectionView connection(UUID orgId) {
		return orgTx.inOrg(orgId, Permission.VIEW_AUDIT, () -> view(store.connection(orgId)));
	}

	ConnectionView connect(UUID orgId, ConnectRequest request) {
		UUID actor = currentUser.get().id();
		orgTx.inOrg(orgId, Permission.EDIT_ORGANIZATION, () -> null);
		if (!cipher.configured()) {
			throw new ServiceUnavailableException("Jira is not set up on this server.");
		}
		Credentials credentials = new Credentials(request.siteUrl(), request.accountEmail(), request.apiToken());
		try {
			jira.myself(credentials);
		}
		catch (JiraException ex) {
			if (ex.code().equals("UNAVAILABLE")) {
				throw new ServiceUnavailableException("Jira did not answer. Try again in a moment.");
			}
			throw new UnprocessableException("Jira did not accept that email and API token.");
		}
		TokenCipher.Sealed sealed = cipher.seal(orgId, request.apiToken());
		return orgTx.inOrg(orgId, Permission.EDIT_ORGANIZATION, () -> {
			if (store.connection(orgId).isEmpty()) {
				limits.require(orgId, Limit.INTEGRATIONS);
			}
			store.saveConnection(orgId, request.siteUrl(), request.accountEmail(), sealed, actor);
			auditLog.record(orgId, "JIRA_CONNECTED", "ORGANIZATION", orgId, Map.of("siteUrl", request.siteUrl()));
			return view(store.connection(orgId));
		});
	}

	void disconnect(UUID orgId) {
		orgTx.inOrg(orgId, Permission.EDIT_ORGANIZATION, () -> {
			if (store.deleteConnection(orgId)) {
				auditLog.record(orgId, "JIRA_DISCONNECTED", "ORGANIZATION", orgId, Map.of());
			}
			return null;
		});
	}

	ProjectLinkView projectLink(UUID orgId, UUID projectId) {
		return orgTx.inOrg(orgId, Permission.VIEW, () -> {
			projects.requireStatus(orgId, projectId);
			return new ProjectLinkView(store.projectKey(orgId, projectId).orElse(null),
					store.connection(orgId).isPresent());
		});
	}

	ProjectLinkView linkProject(UUID orgId, UUID projectId, String key) {
		UUID actor = currentUser.get().id();
		Credentials credentials = orgTx.inOrg(orgId, Permission.MANAGE_PROJECTS, () -> {
			projects.requireStatus(orgId, projectId);
			return credentials(orgId).orElseThrow(() -> new UnprocessableException("Connect Jira first."));
		});
		try {
			jira.project(credentials, key);
		}
		catch (JiraException ex) {
			throw new UnprocessableException("Jira has no project " + key + " that this account can see.");
		}
		return orgTx.inOrg(orgId, Permission.MANAGE_PROJECTS, () -> {
			store.linkProject(orgId, projectId, key, actor);
			auditLog.record(orgId, "JIRA_PROJECT_LINKED", "PROJECT", projectId, Map.of("jiraProjectKey", key));
			return new ProjectLinkView(key, true);
		});
	}

	ImportResult importTickets(UUID orgId, UUID projectId) {
		record Source(Credentials credentials, String key) {
		}
		Source source = orgTx.inOrg(orgId, Permission.EDIT_TASKS, () -> {
			projects.requireStatus(orgId, projectId);
			String key = store.projectKey(orgId, projectId)
				.orElseThrow(() -> new UnprocessableException("Link a Jira project first."));
			return new Source(credentials(orgId).orElseThrow(() -> new UnprocessableException("Connect Jira first.")),
					key);
		});
		java.util.List<Issue> issues;
		try {
			issues = jira.openIssues(source.credentials(), source.key());
		}
		catch (JiraException ex) {
			throw new ServiceUnavailableException("Jira did not answer. Try again in a moment.");
		}
		return orgTx.inOrg(orgId, Permission.EDIT_TASKS, () -> {
			Set<String> existing = tasks.jiraKeys(orgId, projectId);
			int created = 0;
			for (Issue issue : issues) {
				if (existing.add(issue.key())) {
					tasks.createImported(orgId, projectId, issue.summary(), issue.description(), issue.key(),
							severityOfBug(issue));
					created++;
				}
			}
			ImportResult result = new ImportResult(created, issues.size() - created);
			auditLog.record(orgId, "JIRA_IMPORTED", "PROJECT", projectId,
					Map.of("created", result.created(), "skipped", result.skipped()));
			return result;
		});
	}

	TaskJiraView forTask(UUID orgId, UUID taskId) {
		return orgTx.inOrg(orgId, Permission.VIEW, () -> view(orgId, taskId));
	}

	/** Repeats whatever has not reached Jira yet. */
	TaskJiraView retry(UUID orgId, UUID taskId) {
		orgTx.inOrg(orgId, Permission.EDIT_TASKS, () -> view(orgId, taskId));
		Optional<TaskPullRequest> pr = orgTx.inOrg(orgId, Permission.VIEW, () -> pullRequests.forTask(orgId, taskId));
		pr.ifPresent(p -> pullRequestOpened(orgId, taskId, p.number(), p.url()));
		boolean done = orgTx.inOrg(orgId, Permission.VIEW,
				() -> taskAccess.find(orgId, taskId).map(t -> "DONE".equals(t.status())).orElse(false));
		if (done) {
			delivered(orgId, taskId);
		}
		return forTask(orgId, taskId);
	}

	void pullRequestOpened(UUID orgId, UUID taskId, int number, String url) {
		sync(orgId, taskId, true, (credentials, key, current) -> {
			if (current.map(s -> s.prLinkedAt() != null).orElse(false)) {
				return new Outcome(true, false, null);
			}
			jira.addLink(credentials, key, url, "Pull request #" + number);
			return new Outcome(true, false, null);
		});
	}

	void delivered(UUID orgId, UUID taskId) {
		sync(orgId, taskId, false, (credentials, key, current) -> {
			if (current.map(s -> s.doneSyncedAt() != null).orElse(false)) {
				return new Outcome(false, true, null);
			}
			Optional<String> transition = jira.doneTransition(credentials, key);
			if (transition.isPresent()) {
				jira.transition(credentials, key, transition.get());
				return new Outcome(false, true, null);
			}
			jira.comment(credentials, key, "Done in Project Brain.");
			return new Outcome(false, true, NO_DONE);
		});
	}

	private record Outcome(boolean prLinked, boolean doneSynced, String warning) {
	}

	private interface Step {

		Outcome run(Credentials credentials, String key, Optional<JiraStore.Sync> current);

	}

	/** One sync for a task with a ticket, whose result or failure is recorded on the task. Never throws. */
	private void sync(UUID orgId, UUID taskId, boolean forPullRequest, Step step) {
		try {
			record Target(Credentials credentials, String key, Optional<JiraStore.Sync> current) {
			}
			Optional<Target> target = orgTx.withOrgContext(NO_PERSON, orgId, () -> tasks.jiraKeyOf(orgId, taskId)
				.flatMap(key -> credentials(orgId).map(c -> new Target(c, key, store.sync(orgId, taskId)))));
			if (target.isEmpty()) {
				return;
			}
			Outcome outcome;
			try {
				outcome = step.run(target.get().credentials(), target.get().key(), target.get().current());
			}
			catch (JiraException ex) {
				outcome = new Outcome(false, false, ex.code().equals("UNAVAILABLE") ? "Jira did not answer. Try again."
						: "Jira refused the change (" + ex.code() + "). Check the connection and try again.");
			}
			Outcome done = outcome;
			orgTx.withOrgContext(NO_PERSON, orgId, () -> {
				store.recordSync(orgId, taskId, done.prLinked(), done.doneSynced(), done.warning());
				return null;
			});
		}
		catch (RuntimeException ex) {
			log.warn("Jira sync for task {} failed: {}", taskId, ex.getClass().getSimpleName());
		}
	}

	private Optional<Credentials> credentials(UUID orgId) {
		if (!cipher.configured()) {
			return Optional.empty();
		}
		return store.connection(orgId)
			.flatMap(c -> store.token(orgId)
				.map(sealed -> new Credentials(c.siteUrl(), c.accountEmail(), cipher.open(orgId, sealed))));
	}

	private TaskJiraView view(UUID orgId, UUID taskId) {
		taskAccess.find(orgId, taskId).orElseThrow(() -> new NotFoundException("Task not found."));
		String key = tasks.jiraKeyOf(orgId, taskId)
			.orElseThrow(() -> new NotFoundException("This task did not come from Jira."));
		String site = store.connection(orgId).map(JiraStore.Connection::siteUrl).orElse(null);
		Optional<JiraStore.Sync> sync = store.sync(orgId, taskId);
		return new TaskJiraView(key, site == null ? null : site + "/browse/" + key,
				sync.map(JiraStore.Sync::lastError).orElse(null),
				sync.map(s -> s.prLinkedAt() != null).orElse(false), sync.map(s -> s.doneSyncedAt() != null).orElse(false));
	}

	private ConnectionView view(Optional<JiraStore.Connection> connection) {
		return connection.map(c -> new ConnectionView(true, cipher.configured(), c.siteUrl(), c.accountEmail()))
			.orElseGet(() -> new ConnectionView(false, cipher.configured(), null, null));
	}

	/** A Jira Bug becomes a defect, its severity taken from the Jira priority; any other ticket is a task (null). */
	static String severityOfBug(JiraClient.Issue issue) {
		if (!"bug".equalsIgnoreCase(issue.issueType().strip())) {
			return null;
		}
		return switch (issue.priority().strip().toLowerCase(java.util.Locale.ROOT)) {
			case "highest" -> "CRITICAL";
			case "high" -> "HIGH";
			case "low", "lowest" -> "LOW";
			default -> "MEDIUM";
		};
	}

}
