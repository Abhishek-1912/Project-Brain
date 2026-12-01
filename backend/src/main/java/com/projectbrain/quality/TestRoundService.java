package com.projectbrain.quality;

import java.util.ArrayList;
import java.util.List;
import java.util.Map;
import java.util.Optional;
import java.util.UUID;

import com.projectbrain.agent.api.AgentRunGuard;
import com.projectbrain.audit.api.AuditLog;
import com.projectbrain.delivery.api.PullRequestReviews;
import com.projectbrain.delivery.api.QaChanges;
import com.projectbrain.identity.api.CurrentUserProvider;
import com.projectbrain.organization.api.ApprovalSettings;
import com.projectbrain.organization.api.OrgTx;
import com.projectbrain.organization.api.Permission;
import com.projectbrain.quality.api.AutomatedResults;
import com.projectbrain.quality.api.NewCase;
import com.projectbrain.quality.api.RoundView;
import com.projectbrain.quality.api.RoundView.CaseView;
import com.projectbrain.quality.api.Testing;
import com.projectbrain.shared.web.ConflictException;
import com.projectbrain.shared.web.ForbiddenException;
import com.projectbrain.shared.web.NotFoundException;
import com.projectbrain.shared.web.UnprocessableException;
import com.projectbrain.task.api.TaskTesting;
import com.projectbrain.task.api.TaskTesting.TestingTask;
import com.projectbrain.team.api.JobRoleLookup;
import com.projectbrain.team.api.ProjectTeamLookup;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.beans.factory.ObjectProvider;
import org.springframework.jdbc.core.simple.JdbcClient;
import org.springframework.stereotype.Service;

/** Testing rounds: the cases people work through and the QA sign-off that moves the task on. */
@Service
class TestRoundService implements Testing {

	static final int MAX_CASES = 50;

	private static final String QA_ROLE = "QA";

	private static final Logger log = LoggerFactory.getLogger(TestRoundService.class);

	private final TestRoundStore store;

	private final OrgTx orgTx;

	private final CurrentUserProvider currentUser;

	private final AuditLog auditLog;

	private final TaskTesting tasks;

	private final JobRoleLookup jobRoles;

	private final ProjectTeamLookup team;

	private final ApprovalSettings approvalSettings;

	private final AgentRunGuard agentRuns;

	/** Looked up when used: pull request reviews depend on task approvals, which depend on testing. */
	private final ObjectProvider<PullRequestReviews> pullRequests;

	private final JdbcClient jdbc;

	/** Looked up when used: the check reports back to testing. */
	private final ObjectProvider<QaChanges> qaChanges;

	TestRoundService(TestRoundStore store, OrgTx orgTx, CurrentUserProvider currentUser, AuditLog auditLog,
			TaskTesting tasks, JobRoleLookup jobRoles, ProjectTeamLookup team, ApprovalSettings approvalSettings,
			AgentRunGuard agentRuns, ObjectProvider<PullRequestReviews> pullRequests, JdbcClient jdbc,
			ObjectProvider<QaChanges> qaChanges) {
		this.qaChanges = qaChanges;
		this.store = store;
		this.orgTx = orgTx;
		this.currentUser = currentUser;
		this.auditLog = auditLog;
		this.tasks = tasks;
		this.jobRoles = jobRoles;
		this.team = team;
		this.approvalSettings = approvalSettings;
		this.agentRuns = agentRuns;
		this.pullRequests = pullRequests;
		this.jdbc = jdbc;
	}

	TestRounds rounds(UUID orgId, UUID taskId) {
		UUID actor = currentUser.get().id();
		return orgTx.inOrg(orgId, Permission.VIEW, () -> {
			TestingTask task = requireTask(orgId, taskId);
			return new TestRounds(store.all(orgId, taskId), canSignOff(orgId, taskId, task, actor));
		});
	}

	RoundView addCase(UUID orgId, UUID taskId, String title, String steps, String expected) {
		UUID actor = currentUser.get().id();
		return orgTx.inOrg(orgId, Permission.EDIT_TASKS, () -> {
			UUID round = requireOpenRound(orgId, taskId);
			List<CaseView> cases = store.cases(orgId, round);
			if (cases.size() >= MAX_CASES) {
				throw new UnprocessableException("A testing round holds at most 50 test cases.");
			}
			store.insertCase(orgId, round, cases.size(), title.strip(), steps, expected, "PERSON", actor);
			store.touch(orgId, round, null);
			return store.byId(orgId, round).orElseThrow();
		});
	}

	RoundView editCase(UUID orgId, UUID taskId, UUID caseId, CaseEdit edit) {
		UUID actor = currentUser.get().id();
		return orgTx.inOrg(orgId, Permission.EDIT_TASKS, () -> {
			UUID round = requireOpenRound(orgId, taskId);
			List<CaseView> cases = store.cases(orgId, round);
			CaseView item = requireCase(cases, caseId);
			if (edit.title() != null || edit.steps() != null || edit.expectedResult() != null) {
				store.updateCase(orgId, caseId, edit.title() != null ? edit.title().strip() : item.title(),
						edit.steps() != null ? edit.steps().orElse(null) : item.steps(),
						edit.expectedResult() != null ? edit.expectedResult().orElse(null) : item.expectedResult(),
						actor);
			}
			if (edit.position() != null) {
				List<CaseView> order = new ArrayList<>(cases);
				order.remove(item);
				order.add(Math.max(0, Math.min(edit.position(), order.size())), item);
				renumber(orgId, order);
			}
			store.touch(orgId, round, null);
			return store.byId(orgId, round).orElseThrow();
		});
	}

	RoundView deleteCase(UUID orgId, UUID taskId, UUID caseId) {
		return orgTx.inOrg(orgId, Permission.EDIT_TASKS, () -> {
			UUID round = requireOpenRound(orgId, taskId);
			List<CaseView> cases = new ArrayList<>(store.cases(orgId, round));
			CaseView item = requireCase(cases, caseId);
			store.deleteCase(orgId, caseId);
			cases.remove(item);
			renumber(orgId, cases);
			store.touch(orgId, round, null);
			return store.byId(orgId, round).orElseThrow();
		});
	}

	RoundView setResult(UUID orgId, UUID taskId, UUID caseId, String result, String note) {
		UUID actor = currentUser.get().id();
		return orgTx.inOrg(orgId, Permission.EDIT_TASKS, () -> {
			TestingTask task = requireTask(orgId, taskId);
			requireApprover(orgId, taskId, task, actor);
			UUID round = requireOpenRound(orgId, taskId);
			requireCase(store.cases(orgId, round), caseId);
			store.setResult(orgId, caseId, result, blankToNull(note), actor);
			store.touch(orgId, round, null);
			return store.byId(orgId, round).orElseThrow();
		});
	}

	RoundView signOff(UUID orgId, UUID taskId, SignOff request) {
		UUID actor = currentUser.get().id();
		// Checked before anything is asked of GitHub, so only a person who may sign off can set off the QA check.
		orgTx.inOrg(orgId, Permission.EDIT_TASKS, () -> {
			TestingTask task = requireTask(orgId, taskId);
			if (agentRuns.hasActiveRun(orgId, taskId)) {
				throw new ConflictException("An agent is working on this task.");
			}
			requireApprover(orgId, taskId, task, actor);
			return null;
		});
		// GitHub is asked outside the transaction, as approval does.
		Optional<String> liveHead = pullRequests.getObject().liveHead(orgId, taskId);
		if (liveHead.isPresent() && request.headSha() == null) {
			throw new UnprocessableException("Signing off code needs the commit you tested.");
		}
		if (liveHead.isPresent() && !liveHead.get().equals(request.headSha())) {
			throw new ConflictException("The pull request changed. Look at the new commits and test again.");
		}
		if ("PASSED".equals(request.outcome())) {
			qaChanges.getObject().requireCleared(orgId, taskId);
		}
		String note = blankToNull(request.note());
		record Done(RoundView round, String feedback) {
		}
		Done done = orgTx.inOrg(orgId, Permission.EDIT_TASKS, () -> {
			TestingTask task = requireTask(orgId, taskId);
			if (agentRuns.hasActiveRun(orgId, taskId)) {
				throw new ConflictException("An agent is working on this task.");
			}
			requireApprover(orgId, taskId, task, actor);
			UUID round = requireOpenRound(orgId, taskId);
			RoundView current = store.byId(orgId, round).orElseThrow();
			if (current.version() != request.version()) {
				throw new ConflictException("The testing round was changed by someone else. Reload and try again.");
			}
			boolean passed = "PASSED".equals(request.outcome());
			List<CaseView> failed = current.cases().stream().filter(item -> "FAIL".equals(item.result())).toList();
			String feedback = null;
			if (passed) {
				if (!failed.isEmpty() || current.cases().stream().anyMatch(item -> "PENDING".equals(item.result()))) {
					throw new UnprocessableException("Mark every test case before passing.");
				}
				if (current.testsFailed() != null && current.testsFailed() > 0 && note == null) {
					throw new UnprocessableException("Failing automated tests need a note.");
				}
			}
			else {
				if (failed.isEmpty() && note == null) {
					throw new UnprocessableException("Failing testing needs a failed test case or a note.");
				}
				feedback = feedback(failed, note);
			}
			store.setStatus(orgId, round, passed ? "PASSED" : "FAILED", liveHead.orElse(null), note, actor);
			auditLog.record(orgId, passed ? "TEST_ROUND_PASSED" : "TEST_ROUND_FAILED", "TEST_ROUND", round,
					Map.of("taskId", taskId.toString(), "roundNumber", current.number()));
			if (passed) {
				tasks.testingPassed(orgId, taskId, actor);
			}
			else {
				tasks.testingFailed(orgId, taskId, actor, feedback);
			}
			return new Done(store.byId(orgId, round).orElseThrow(), feedback);
		});
		if (done.feedback() != null) {
			pullRequests.getObject().publishRejection(orgId, taskId, displayName(orgId, actor), done.feedback())
				.ifPresent(warning -> log.warn("Testing feedback for task {} did not reach GitHub", taskId));
		}
		return done.round();
	}

	@Override
	public UUID openRound(UUID orgId, UUID projectId, UUID taskId, String testedSha) {
		// A merge made on GitHub can leave a round open on a task that is later submitted again.
		cancelOpenRound(orgId, taskId, tasks.latestSubmitter(orgId, taskId));
		Optional<RoundView> previous = store.latest(orgId, taskId);
		UUID round = store.insertRound(orgId, projectId, taskId, store.nextNumber(orgId, taskId), testedSha);
		previous.ifPresent(earlier -> store.copyCases(orgId, earlier.id(), round));
		return round;
	}

	@Override
	public void cancelOpenRound(UUID orgId, UUID taskId, UUID actor) {
		store.lockOpen(orgId, taskId).ifPresent(round -> {
			store.setStatus(orgId, round, "CANCELLED", null, null, null);
			// Also called by background work, which has no signed-in user.
			if (actor != null) {
				auditLog.recordAs(actor, orgId, "TEST_ROUND_CANCELLED", "TEST_ROUND", round,
						Map.of("taskId", taskId.toString()));
			}
		});
	}

	@Override
	public Optional<RoundView> latest(UUID orgId, UUID taskId) {
		return store.latest(orgId, taskId);
	}

	@Override
	public Optional<RoundView> lastPassed(UUID orgId, UUID taskId) {
		return store.lastPassed(orgId, taskId);
	}

	@Override
	public Optional<RoundView> open(UUID orgId, UUID taskId) {
		return store.open(orgId, taskId);
	}

	@Override
	public void linkQaRun(UUID orgId, UUID roundId, UUID runId) {
		store.linkQaRun(orgId, roundId, runId);
	}

	@Override
	public boolean startQaCheck(UUID orgId, UUID taskId, String headSha) {
		RoundView round = store.open(orgId, taskId)
			.orElseThrow(() -> new ConflictException("The testing round is not open."));
		if (!headSha.equals(round.testedSha())) {
			store.setTestedSha(orgId, round.id(), headSha);
		}
		if (round.qaBaseSha() != null) {
			return false;
		}
		store.setQaBase(orgId, round.id(), headSha);
		return true;
	}

	@Override
	public void qaChecked(UUID orgId, UUID roundId, String testedSha) {
		store.setQaBase(orgId, roundId, null);
		if (testedSha != null) {
			store.setTestedSha(orgId, roundId, testedSha);
		}
	}

	@Override
	public void updateTestedSha(UUID orgId, UUID taskId, String sha) {
		store.lockOpen(orgId, taskId).ifPresent(round -> store.setTestedSha(orgId, round, sha));
	}

	@Override
	public void recordQaResult(UUID orgId, UUID roundId, UUID runId, String newHeadSha, AutomatedResults results,
			List<NewCase> cases) {
		store.deleteAgentCases(orgId, roundId);
		store.setQaResult(orgId, roundId, runId, newHeadSha, results);
		int room = MAX_CASES - store.cases(orgId, roundId).size();
		store.addAgentCases(orgId, roundId, cases.stream().limit(Math.max(0, room)).toList());
	}

	@Override
	public void failByAgent(UUID orgId, UUID roundId, UUID actor, String note) {
		RoundView round = store.byId(orgId, roundId).filter(found -> "OPEN".equals(found.status()))
			.orElseThrow(() -> new ConflictException("The testing round is not open."));
		UUID taskId = jdbc.sql("SELECT task_id FROM brain.test_rounds WHERE organization_id = :orgId AND id = :id")
			.param("orgId", orgId)
			.param("id", roundId)
			.query(UUID.class)
			.single();
		store.setStatus(orgId, roundId, "FAILED", null, note, null);
		auditLog.recordAs(actor, orgId, "TEST_ROUND_FAILED", "TEST_ROUND", roundId,
				Map.of("taskId", taskId.toString(), "roundNumber", round.number(), "byAgent", true));
		tasks.testingFailed(orgId, taskId, actor, note);
	}

	private boolean canSignOff(UUID orgId, UUID taskId, TestingTask task, UUID actor) {
		Optional<UUID> qa = jobRoles.findActiveByName(orgId, QA_ROLE);
		return qa.isPresent() && approvers(orgId, taskId, task, qa.get()).contains(actor);
	}

	private void requireApprover(UUID orgId, UUID taskId, TestingTask task, UUID actor) {
		UUID qa = jobRoles.findActiveByName(orgId, QA_ROLE)
			.orElseThrow(() -> new ConflictException("Add a QA job role to the organization first."));
		if (!approvers(orgId, taskId, task, qa).contains(actor)) {
			throw new ForbiddenException("You cannot sign off testing for this task.");
		}
	}

	private java.util.Set<UUID> approvers(UUID orgId, UUID taskId, TestingTask task, UUID qaRole) {
		return team.approvers(orgId, task.projectId(), qaRole, tasks.latestSubmitter(orgId, taskId),
				approvalSettings.allowsSelfApproval(orgId)).userIds();
	}

	private TestingTask requireTask(UUID orgId, UUID taskId) {
		return tasks.find(orgId, taskId).orElseThrow(() -> new NotFoundException("Task not found."));
	}

	private UUID requireOpenRound(UUID orgId, UUID taskId) {
		TestingTask task = requireTask(orgId, taskId);
		if (!"IN_TESTING".equals(task.status())) {
			throw new ConflictException("The task is not in testing.");
		}
		return store.lockOpen(orgId, taskId).orElseThrow(() -> new ConflictException("The task is not in testing."));
	}

	private static CaseView requireCase(List<CaseView> cases, UUID caseId) {
		return cases.stream()
			.filter(item -> item.id().equals(caseId))
			.findFirst()
			.orElseThrow(() -> new NotFoundException("Test case not found."));
	}

	private void renumber(UUID orgId, List<CaseView> order) {
		for (int i = 0; i < order.size(); i++) {
			if (order.get(i).position() != i) {
				store.setPosition(orgId, order.get(i).id(), i);
			}
		}
	}

	private static String feedback(List<CaseView> failed, String note) {
		StringBuilder text = new StringBuilder("Testing failed.");
		for (CaseView item : failed) {
			text.append("\n- ").append(item.title());
			if (item.resultNote() != null) {
				text.append(": ").append(item.resultNote());
			}
		}
		if (note != null) {
			text.append("\n\n").append(note);
		}
		return text.toString();
	}

	private String displayName(UUID orgId, UUID actor) {
		return orgTx.inOrg(orgId, Permission.VIEW, () -> jdbc
			.sql("SELECT display_name FROM brain.profiles WHERE id = :id")
			.param("id", actor)
			.query(String.class)
			.optional()
			.filter(name -> name != null && !name.isBlank())
			.orElse("a tester"));
	}

	private static String blankToNull(String text) {
		return text == null || text.isBlank() ? null : text.strip();
	}

	record TestRounds(List<RoundView> rounds, boolean canSignOff) {
	}

	/** A null component was absent; Optional.empty() was an explicit null. */
	record CaseEdit(String title, Optional<String> steps, Optional<String> expectedResult, Integer position) {
	}

	record SignOff(String outcome, String note, String headSha, long version) {
	}

}
