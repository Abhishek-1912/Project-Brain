package com.projectbrain.quality;

import java.sql.SQLException;
import java.time.OffsetDateTime;
import java.util.LinkedHashSet;
import java.util.List;
import java.util.Map;
import java.util.Objects;
import java.util.Optional;
import java.util.Set;
import java.util.UUID;
import java.util.stream.Collectors;

import com.projectbrain.agent.api.ReleaseNotesWriter;
import com.projectbrain.audit.api.AuditLog;
import com.projectbrain.delivery.api.ReleasePublisher;
import com.projectbrain.delivery.api.ReleasePublisher.PublishException;
import com.projectbrain.delivery.api.RepositoryReader;
import com.projectbrain.identity.api.CurrentUserProvider;
import com.projectbrain.organization.api.OrgTx;
import com.projectbrain.organization.api.Permission;
import com.projectbrain.project.api.ProjectLookup;
import com.projectbrain.project.api.ProjectStatus;
import com.projectbrain.quality.ReleaseStore.Release;
import com.projectbrain.shared.web.ConflictException;
import com.projectbrain.shared.web.NotFoundException;
import com.projectbrain.shared.web.UnprocessableException;
import com.projectbrain.task.api.TaskReleases;
import com.projectbrain.task.api.TaskReleases.ReleaseTask;
import org.springframework.dao.DataIntegrityViolationException;
import org.springframework.stereotype.Service;

/** Releases: a named group of Done work that the Owner signs off, after which nothing about it changes. */
@Service
class ReleaseService {

	private static final String SIGNED = "A signed-off release cannot be changed.";

	private static final String PENDING = "Not published to GitHub yet.";

	private static final String UNIQUE_VIOLATION = "23505";

	private static final Set<String> SEVERE = Set.of("CRITICAL", "HIGH");

	private final ReleaseStore store;

	private final OrgTx orgTx;

	private final CurrentUserProvider currentUser;

	private final AuditLog auditLog;

	private final ProjectLookup projects;

	private final TaskReleases tasks;

	private final RepositoryReader repositories;

	private final ReleasePublisher publisher;

	private final ReleaseNotesWriter notesWriter;

	ReleaseService(ReleaseStore store, OrgTx orgTx, CurrentUserProvider currentUser, AuditLog auditLog,
			ProjectLookup projects, TaskReleases tasks, RepositoryReader repositories, ReleasePublisher publisher,
			ReleaseNotesWriter notesWriter) {
		this.notesWriter = notesWriter;
		this.store = store;
		this.orgTx = orgTx;
		this.currentUser = currentUser;
		this.auditLog = auditLog;
		this.projects = projects;
		this.tasks = tasks;
		this.repositories = repositories;
		this.publisher = publisher;
	}

	List<ReleaseSummary> list(UUID orgId, UUID projectId) {
		return orgTx.inOrg(orgId, Permission.VIEW, () -> {
			projects.requireStatus(orgId, projectId);
			return store.list(orgId, projectId).stream().map(ReleaseSummary::from).toList();
		});
	}

	ReleaseDetail get(UUID orgId, UUID releaseId) {
		return orgTx.inOrg(orgId, Permission.VIEW, () -> detail(orgId, require(orgId, releaseId)));
	}

	List<ReleaseTask> available(UUID orgId, UUID projectId) {
		return orgTx.inOrg(orgId, Permission.VIEW, () -> {
			projects.requireStatus(orgId, projectId);
			Set<UUID> released = store.releasedElsewhere(orgId, projectId, null);
			return tasks.done(orgId, projectId).stream().filter(task -> !released.contains(task.id())).toList();
		});
	}

	ReleaseDetail create(UUID orgId, UUID projectId, String name) {
		UUID actor = currentUser.get().id();
		return orgTx.inOrg(orgId, Permission.MANAGE_PROJECTS, () -> {
			requireWritable(orgId, projectId);
			UUID id = UUID.randomUUID();
			uniquely(() -> store.insert(orgId, projectId, id, name.strip(), actor));
			audit(orgId, "RELEASE_CREATED", id, Map.of("projectId", projectId.toString()));
			return detail(orgId, require(orgId, id));
		});
	}

	/** notes is null when absent, and empty for an explicit null that clears them. */
	ReleaseDetail update(UUID orgId, UUID releaseId, String name, Optional<String> notes, long version) {
		return orgTx.inOrg(orgId, Permission.MANAGE_PROJECTS, () -> {
			Release release = requireDraft(orgId, releaseId, version);
			String nextName = name == null ? release.name() : name.strip();
			String nextNotes = notes == null ? release.notes() : notes.orElse(null);
			List<String> changed = new java.util.ArrayList<>();
			if (!nextName.equals(release.name())) {
				changed.add("name");
			}
			if (!Objects.equals(nextNotes, release.notes())) {
				changed.add("notes");
			}
			if (!changed.isEmpty()) {
				uniquely(() -> store.update(orgId, releaseId, nextName, nextNotes));
				audit(orgId, "RELEASE_UPDATED", releaseId,
						Map.of("projectId", release.projectId().toString(), "changedFields", changed));
			}
			return detail(orgId, require(orgId, releaseId));
		});
	}

	void delete(UUID orgId, UUID releaseId) {
		orgTx.inOrg(orgId, Permission.MANAGE_PROJECTS, () -> {
			Release release = requireDraft(orgId, releaseId, null);
			store.delete(orgId, releaseId);
			audit(orgId, "RELEASE_DELETED", releaseId, Map.of("projectId", release.projectId().toString()));
			return null;
		});
	}

	ReleaseDetail setItems(UUID orgId, UUID releaseId, List<UUID> taskIds, long version) {
		return orgTx.inOrg(orgId, Permission.MANAGE_PROJECTS, () -> {
			Release release = requireDraft(orgId, releaseId, version);
			Set<UUID> wanted = new LinkedHashSet<>(taskIds);
			List<ReleaseTask> found = tasks.lock(orgId, release.projectId(), wanted);
			Set<UUID> elsewhere = store.releasedElsewhere(orgId, release.projectId(), releaseId);
			if (found.size() != wanted.size() || found.stream().anyMatch(task -> !"DONE".equals(task.status()))
					|| wanted.stream().anyMatch(elsewhere::contains)) {
				throw new UnprocessableException("Only Done tasks that are not in another release can be added.");
			}
			store.replaceItems(orgId, releaseId, wanted);
			audit(orgId, "RELEASE_UPDATED", releaseId,
					Map.of("projectId", release.projectId().toString(), "itemCount", wanted.size()));
			return detail(orgId, require(orgId, releaseId));
		});
	}

	/** A draft built from the tasks; nothing is saved. */
	String draftNotes(UUID orgId, UUID releaseId) {
		return orgTx.inOrg(orgId, Permission.MANAGE_PROJECTS, () -> {
			Release release = require(orgId, releaseId);
			if (release.signedOff()) {
				throw new ConflictException(SIGNED);
			}
			List<ReleaseTask> items = items(orgId, release);
			return ReleaseNotesDraft.build(release.name(), draftItems(items, "TASK"), draftItems(items, "DEFECT"),
					draftItems(tasks.openDefects(orgId, release.projectId()), "DEFECT"));
		});
	}

	/** Rewrites a draft of the notes with AI. Nothing is saved; a person edits the answer and saves it. */
	String improveNotes(UUID orgId, UUID releaseId, String draft) {
		record Input(UUID projectId, String name, List<ReleaseNotesWriter.Item> items) {
		}
		Input input = orgTx.inOrg(orgId, Permission.MANAGE_PROJECTS, () -> {
			Release release = require(orgId, releaseId);
			if (release.signedOff()) {
				throw new ConflictException(SIGNED);
			}
			requireWritable(orgId, release.projectId());
			List<ReleaseTask> items = items(orgId, release);
			Map<UUID, String> descriptions = tasks.descriptions(orgId, items.stream().map(ReleaseTask::id).toList());
			return new Input(release.projectId(), release.name(), items.stream()
				.map(task -> new ReleaseNotesWriter.Item(task.title(), descriptions.getOrDefault(task.id(), "")))
				.toList());
		});
		return notesWriter.improve(orgId, input.projectId(), input.name(), draft, input.items());
	}

	ReleaseDetail signOff(UUID orgId, UUID releaseId, boolean confirmOpenDefects, long version) {
		UUID actor = currentUser.get().id();
		boolean linked = orgTx.inOrg(orgId, Permission.SIGN_OFF_RELEASES, () -> {
			Release release = requireDraft(orgId, releaseId, version);
			List<UUID> ids = store.itemIds(orgId, releaseId);
			List<ReleaseTask> items = tasks.lock(orgId, release.projectId(), ids);
			if (items.isEmpty()) {
				throw new UnprocessableException("Add at least one task before signing off.");
			}
			List<ReleaseTask> notDone = items.stream().filter(task -> !"DONE".equals(task.status())).toList();
			if (!notDone.isEmpty()) {
				throw new ConflictException("Some items are not Done: " + titles(notDone) + ".");
			}
			List<ReleaseTask> untested = items.stream()
				.filter(task -> !tasks.testedForRelease(orgId, task.id()))
				.toList();
			if (!untested.isEmpty()) {
				throw new ConflictException("Some items have not passed testing: " + titles(untested) + ".");
			}
			List<ReleaseTask> severe = tasks.openDefects(orgId, release.projectId())
				.stream()
				.filter(defect -> SEVERE.contains(defect.severity()))
				.toList();
			if (!severe.isEmpty() && !confirmOpenDefects) {
				throw new ConflictException("Open critical or high defects: " + titles(severe)
						+ ". Confirm to sign off anyway.", "OPEN_DEFECTS");
			}
			boolean repository = repositories.find(orgId, release.projectId()).isPresent();
			// The pending message stays if the server stops before GitHub answers, so Retry is offered.
			store.signOff(orgId, releaseId, actor, repository ? ReleaseTags.of(release.name(), releaseId) : null,
					repository ? PENDING : null);
			audit(orgId, "RELEASE_SIGNED_OFF", releaseId, Map.of("projectId", release.projectId().toString(),
					"itemCount", items.size(), "openSevereDefects", severe.size()));
			return repository;
		});
		if (linked) {
			publish(orgId, releaseId);
		}
		return get(orgId, releaseId);
	}

	ReleaseDetail retry(UUID orgId, UUID releaseId) {
		orgTx.inOrg(orgId, Permission.SIGN_OFF_RELEASES, () -> {
			Release release = require(orgId, releaseId);
			if (!release.signedOff() || release.githubError() == null) {
				throw new ConflictException("There is nothing to retry.");
			}
			return null;
		});
		publish(orgId, releaseId);
		return get(orgId, releaseId);
	}

	/** GitHub is called outside any transaction. A failure is stored on the release and never undoes the sign-off. */
	private void publish(UUID orgId, UUID releaseId) {
		Release release = orgTx.inOrg(orgId, Permission.SIGN_OFF_RELEASES, () -> require(orgId, releaseId));
		try {
			String sha = release.tagSha();
			if (sha == null) {
				String head = publisher.defaultBranchHead(orgId, release.projectId());
				sha = orgTx.inOrg(orgId, Permission.SIGN_OFF_RELEASES,
						() -> store.keepTagSha(orgId, releaseId, head));
			}
			String url = publisher.publish(orgId, release.projectId(), release.gitTag(), release.name(),
					release.notes() == null ? "" : release.notes(), sha);
			orgTx.inOrg(orgId, Permission.SIGN_OFF_RELEASES, () -> {
				store.published(orgId, releaseId, url);
				audit(orgId, "RELEASE_GITHUB_PUBLISHED", releaseId,
						Map.of("projectId", release.projectId().toString(), "tag", release.gitTag()));
				return null;
			});
		}
		catch (PublishException ex) {
			orgTx.inOrg(orgId, Permission.SIGN_OFF_RELEASES, () -> {
				store.publishFailed(orgId, releaseId, ex.getMessage());
				return null;
			});
		}
	}

	private Release require(UUID orgId, UUID releaseId) {
		return store.find(orgId, releaseId).orElseThrow(() -> new NotFoundException("Release not found."));
	}

	private Release requireDraft(UUID orgId, UUID releaseId, Long version) {
		Release release = store.lock(orgId, releaseId)
			.orElseThrow(() -> new NotFoundException("Release not found."));
		if (release.signedOff()) {
			throw new ConflictException(SIGNED);
		}
		requireWritable(orgId, release.projectId());
		if (version != null && release.version() != version) {
			throw new ConflictException("The release was changed by someone else. Reload and try again.");
		}
		return release;
	}

	private void requireWritable(UUID orgId, UUID projectId) {
		if (projects.requireStatus(orgId, projectId) == ProjectStatus.ARCHIVED) {
			throw new ConflictException("The project is archived.");
		}
	}

	private static void uniquely(Runnable write) {
		try {
			write.run();
		}
		catch (DataIntegrityViolationException ex) {
			if (ex.getMostSpecificCause() instanceof SQLException sql && UNIQUE_VIOLATION.equals(sql.getSQLState())) {
				throw new ConflictException("A release with that name already exists.");
			}
			throw ex;
		}
	}

	private List<ReleaseTask> items(UUID orgId, Release release) {
		return tasks.find(orgId, release.projectId(), store.itemIds(orgId, release.id()));
	}

	private ReleaseDetail detail(UUID orgId, Release release) {
		return new ReleaseDetail(release.id(), release.projectId(), release.name(), release.status(), release.notes(),
				release.createdBy(), release.createdAt(), release.signedOffBy(), release.signedOffAt(), release.gitTag(),
				release.tagSha(), release.githubReleaseUrl(), release.githubError(), release.version(),
				items(orgId, release));
	}

	private void audit(UUID orgId, String action, UUID releaseId, Map<String, Object> metadata) {
		auditLog.record(orgId, action, "RELEASE", releaseId, metadata);
	}

	private static String titles(List<ReleaseTask> items) {
		return items.stream().map(ReleaseTask::title).collect(Collectors.joining(", "));
	}

	private static List<ReleaseNotesDraft.Item> draftItems(List<ReleaseTask> items, String type) {
		return items.stream()
			.filter(task -> type.equals(task.type()))
			.map(task -> new ReleaseNotesDraft.Item(task.title(), task.severity()))
			.toList();
	}

	record ReleaseSummary(UUID id, UUID projectId, String name, String status, int itemCount, OffsetDateTime createdAt,
			OffsetDateTime signedOffAt, String gitTag, String githubReleaseUrl, String githubError, long version) {

		static ReleaseSummary from(Release release) {
			return new ReleaseSummary(release.id(), release.projectId(), release.name(), release.status(),
					release.itemCount(), release.createdAt(), release.signedOffAt(), release.gitTag(),
					release.githubReleaseUrl(), release.githubError(), release.version());
		}

	}

	record ReleaseDetail(UUID id, UUID projectId, String name, String status, String notes, UUID createdBy,
			OffsetDateTime createdAt, UUID signedOffBy, OffsetDateTime signedOffAt, String gitTag, String tagSha,
			String githubReleaseUrl, String githubError, long version, List<ReleaseTask> items) {
	}

}
