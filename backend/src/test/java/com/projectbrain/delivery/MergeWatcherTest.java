package com.projectbrain.delivery;

import static com.projectbrain.support.GitHubTestSupport.GITHUB;
import static org.assertj.core.api.Assertions.assertThat;

import java.util.List;
import java.util.UUID;
import java.util.concurrent.CopyOnWriteArrayList;

import com.projectbrain.delivery.api.TaskDeliveredEvent;
import com.projectbrain.support.GitHubTestSupport;
import com.projectbrain.support.TeamApiTestBase;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.test.context.SpringBootTest;
import org.springframework.boot.test.context.TestConfiguration;
import org.springframework.context.annotation.Import;
import org.springframework.context.event.EventListener;
import org.springframework.test.context.DynamicPropertyRegistry;
import org.springframework.test.context.DynamicPropertySource;
import org.springframework.test.context.TestPropertySource;

@SpringBootTest
@Import(MergeWatcherTest.Events.class)
@TestPropertySource(properties = { "SUPABASE_URL=http://127.0.0.1:1", "APP_CORS_ALLOWED_ORIGINS=http://localhost:5173",
		"projectbrain.worker.watchdog-enabled=false", "projectbrain.github.watch-enabled=false" })
class MergeWatcherTest extends TeamApiTestBase {

	@Autowired
	private MergeWatcher watcher;

	@Autowired
	private Events events;

	@DynamicPropertySource
	static void github(DynamicPropertyRegistry registry) {
		GitHubTestSupport.register(registry);
	}

	@BeforeEach
	void reset() throws Exception {
		GITHUB.clear();
		GITHUB.on("POST", "/app/installations/7/access_tokens", 201,
				"{\"token\":\"ghs_test\",\"expires_at\":\"2999-01-01T00:00:00Z\"}");
		GITHUB.on("POST", "/graphql", 200, "{\"data\":{}}");
		events.delivered.clear();
		// Earlier tests leave open pull requests behind; close them so only this test's ones are watched.
		execute("UPDATE brain.task_pull_requests SET state = 'CLOSED' WHERE state = 'OPEN'");
	}

	@Test
	void aMergeAfterApprovalMakesTheTaskDone() throws Exception {
		Seed s = seed("acme", "APPROVED", "abc1234", "abc1234");
		pullIs(s, "closed", true, "abc1234");

		watcher.checkAll();

		assertThat(taskStatus(s)).isEqualTo("DONE");
		assertThat(text("SELECT state || ' ' || merged_sha FROM brain.task_pull_requests WHERE task_id = ?", s.task))
			.isEqualTo("MERGED merge99");
		assertThat(countRows("SELECT count(*) FROM brain.audit_events WHERE organization_id = ? "
				+ "AND action = 'PULL_REQUEST_MERGED' AND metadata->>'approved' = 'true' "
				+ "AND metadata->>'source' = 'GITHUB'", s.org)).isEqualTo(1);
		assertThat(events.delivered).contains(new TaskDeliveredEvent(s.org, s.task));
	}

	@Test
	void aMergeWithoutApprovalIsDoneButRecordedAsUnapproved() throws Exception {
		Seed s = seed("acme", "IN_REVIEW", "abc1234", null);
		pullIs(s, "closed", true, "abc1234");

		watcher.checkAll();

		assertThat(taskStatus(s)).isEqualTo("DONE");
		assertThat(countRows("SELECT count(*) FROM brain.audit_events WHERE organization_id = ? "
				+ "AND action = 'PULL_REQUEST_MERGED' AND metadata->>'approved' = 'false'", s.org)).isEqualTo(1);
	}

	@Test
	void aMergeAtAnotherCommitThanTheApprovedOneIsUnapproved() throws Exception {
		Seed s = seed("acme", "APPROVED", "abc1234", "abc1234");
		pullIs(s, "closed", true, "fff9999");

		watcher.checkAll();

		assertThat(taskStatus(s)).isEqualTo("DONE");
		assertThat(countRows("SELECT count(*) FROM brain.audit_events WHERE organization_id = ? "
				+ "AND action = 'PULL_REQUEST_MERGED' AND metadata->>'approved' = 'false'", s.org)).isEqualTo(1);
	}

	@Test
	void aMergeWhileAnAgentRunsStopsTheRunFirst() throws Exception {
		Seed s = seed("acme", "IN_PROGRESS", "abc1234", null);
		execute("UPDATE brain.ai_runs SET status = 'RUNNING' WHERE id = ?", s.run);
		execute("INSERT INTO brain.worker_tickets (id, organization_id, ai_run_id, ticket_hash, expires_at, used_at) "
				+ "VALUES (?, ?, ?, ?, now(), now())", UUID.randomUUID(), s.org, s.run, UUID.randomUUID().toString().getBytes());
		pullIs(s, "closed", true, "abc1234");

		watcher.checkAll();

		assertThat(text("SELECT status || ' ' || error_code FROM brain.ai_runs WHERE id = ?", s.run))
			.isEqualTo("FAILED STOPPED");
		assertThat(taskStatus(s)).isEqualTo("DONE");
	}

	@Test
	void aClosedPullRequestSendsTheTaskBackToWork() throws Exception {
		Seed s = seed("acme", "IN_REVIEW", "abc1234", null);
		pullIs(s, "closed", false, "abc1234");

		watcher.checkAll();

		assertThat(taskStatus(s)).isEqualTo("IN_PROGRESS");
		assertThat(text("SELECT state FROM brain.task_pull_requests WHERE task_id = ?", s.task)).isEqualTo("CLOSED");
		assertThat(countRows("SELECT count(*) FROM brain.audit_events WHERE organization_id = ? "
				+ "AND action = 'PULL_REQUEST_CLOSED'", s.org)).isEqualTo(1);
		assertThat(events.delivered).isEmpty();
	}

	@Test
	void newCommitsAfterApprovalSendTheTaskBackToReview() throws Exception {
		Seed s = seed("acme", "APPROVED", "abc1234", "abc1234");
		execute("INSERT INTO brain.task_reviews (id, organization_id, project_id, task_id, task_version, action, "
				+ "actor_id, job_role_id, approval_basis, approved_sha) SELECT ?, organization_id, project_id, id, 0, "
				+ "'APPROVED', ?, responsible_job_role_id, 'OWNER_FALLBACK', 'abc1234' FROM brain.tasks WHERE id = ?",
				UUID.randomUUID(), s.owner, s.task);
		pullIs(s, "open", false, "def5678");
		GITHUB.on("POST", "/repos/acme/shop/statuses/abc1234", 201, "{}");

		watcher.checkAll();

		assertThat(taskStatus(s)).isEqualTo("IN_REVIEW");
		assertThat(text("SELECT head_sha || ' ' || coalesce(approved_sha, 'none') FROM brain.task_pull_requests "
				+ "WHERE task_id = ?", s.task)).isEqualTo("def5678 none");
	}

	@Test
	void newCommitsDuringReviewOnlyMoveTheHead() throws Exception {
		Seed s = seed("acme", "IN_REVIEW", "abc1234", null);
		pullIs(s, "open", false, "def5678");

		watcher.checkAll();

		assertThat(taskStatus(s)).isEqualTo("IN_REVIEW");
		assertThat(text("SELECT head_sha FROM brain.task_pull_requests WHERE task_id = ?", s.task)).isEqualTo("def5678");
	}

	@Test
	void newCommitsAfterApprovalReopenTestingWhenTestingIsNeeded() throws Exception {
		Seed s = seed("acme", "APPROVED", "abc1234", "abc1234");
		needsTesting(s);
		execute("INSERT INTO brain.test_rounds (id, organization_id, project_id, task_id, round_number, status, "
				+ "tested_sha) SELECT ?, organization_id, project_id, id, 1, 'PASSED', 'abc1234' FROM brain.tasks "
				+ "WHERE id = ?", UUID.randomUUID(), s.task);
		execute("INSERT INTO brain.task_reviews (id, organization_id, project_id, task_id, task_version, action, "
				+ "actor_id, job_role_id, approval_basis, approved_sha) SELECT ?, organization_id, project_id, id, 0, "
				+ "'APPROVED', ?, responsible_job_role_id, 'OWNER_FALLBACK', 'abc1234' FROM brain.tasks WHERE id = ?",
				UUID.randomUUID(), s.owner, s.task);
		pullIs(s, "open", false, "def5678");
		GITHUB.on("POST", "/repos/acme/shop/statuses/abc1234", 201, "{}");

		watcher.checkAll();

		assertThat(taskStatus(s)).isEqualTo("IN_TESTING");
		assertThat(countRows("SELECT count(*) FROM brain.test_rounds WHERE task_id = ? AND round_number = 2 "
				+ "AND status = 'OPEN' AND tested_sha = 'def5678'", s.task)).isEqualTo(1);
	}

	@Test
	void newCommitsDuringTestingMoveTheRoundsCommit() throws Exception {
		Seed s = seed("acme", "IN_TESTING", "abc1234", null);
		needsTesting(s);
		openRound(s, "abc1234");
		pullIs(s, "open", false, "def5678");

		watcher.checkAll();

		assertThat(taskStatus(s)).isEqualTo("IN_TESTING");
		assertThat(text("SELECT tested_sha FROM brain.test_rounds WHERE task_id = ?", s.task)).isEqualTo("def5678");
	}

	@Test
	void commitsFromARunningQaAgentLeaveTheRoundAlone() throws Exception {
		Seed s = seed("acme", "IN_TESTING", "abc1234", null);
		needsTesting(s);
		openRound(s, "abc1234");
		execute("UPDATE brain.ai_runs SET status = 'RUNNING', run_mode = 'QA', previous_task_status = 'IN_TESTING' "
				+ "WHERE id = ?", s.run);
		pullIs(s, "open", false, "def5678");

		watcher.checkAll();

		assertThat(text("SELECT tested_sha FROM brain.test_rounds WHERE task_id = ?", s.task)).isEqualTo("abc1234");
		assertThat(text("SELECT head_sha FROM brain.task_pull_requests WHERE task_id = ?", s.task)).isEqualTo("def5678");
	}

	@Test
	void newCommitsDuringReviewReopenTestingWhenTestingIsNeeded() throws Exception {
		Seed s = seed("acme", "IN_REVIEW", "abc1234", null);
		needsTesting(s);
		execute("INSERT INTO brain.test_rounds (id, organization_id, project_id, task_id, round_number, status, "
				+ "tested_sha) SELECT ?, organization_id, project_id, id, 1, 'PASSED', 'abc1234' FROM brain.tasks "
				+ "WHERE id = ?", UUID.randomUUID(), s.task);
		pullIs(s, "open", false, "def5678");

		watcher.checkAll();

		assertThat(taskStatus(s)).isEqualTo("IN_TESTING");
	}

	@Test
	void newCommitsDuringTestingAreFollowedEvenAfterTestingIsSwitchedOff() throws Exception {
		Seed s = seed("acme", "IN_TESTING", "abc1234", null);
		needsTesting(s);
		openRound(s, "abc1234");
		execute("UPDATE brain.tasks SET testing_mode = 'OFF' WHERE id = ?", s.task);
		pullIs(s, "open", false, "def5678");

		watcher.checkAll();

		assertThat(text("SELECT tested_sha FROM brain.test_rounds WHERE task_id = ?", s.task)).isEqualTo("def5678");
	}

	@Test
	void aPullRequestClosedDuringTestingSendsTheTaskBackToWork() throws Exception {
		Seed s = seed("acme", "IN_TESTING", "abc1234", null);
		needsTesting(s);
		openRound(s, "abc1234");
		pullIs(s, "closed", false, "abc1234");

		watcher.checkAll();

		assertThat(taskStatus(s)).isEqualTo("IN_PROGRESS");
		assertThat(text("SELECT status FROM brain.test_rounds WHERE task_id = ?", s.task)).isEqualTo("CANCELLED");
	}

	@Test
	void oneFailingRepositoryDoesNotStopTheOthers() throws Exception {
		Seed broken = seed("acme", "IN_REVIEW", "abc1234", null);
		Seed fine = seed("beta", "APPROVED", "abc1234", "abc1234");
		GITHUB.on("GET", "/repos/acme/shop/pulls/5", 502, "{}");
		pullIs(fine, "closed", true, "abc1234");

		watcher.checkAll();

		assertThat(taskStatus(broken)).isEqualTo("IN_REVIEW");
		assertThat(taskStatus(fine)).isEqualTo("DONE");
	}

	private record Seed(UUID owner, UUID org, UUID task, UUID run, String repoOwner) {
	}

	/** A task with status, an open pull request #5 on repoOwner/shop at head, and the agent run that opened it. */
	private static Seed seed(String repoOwner, String status, String head, String approved) throws Exception {
		UUID owner = seedProfile();
		UUID org = seedOrg(owner);
		UUID role = seedJobRole(org, "Backend", true);
		UUID project = seedProject(org, owner, "ACTIVE");
		UUID task = UUID.randomUUID();
		execute("INSERT INTO brain.tasks (id, organization_id, project_id, title, status, created_by, "
				+ "responsible_job_role_id) VALUES (?, ?, ?, 'Add login', ?, ?, ?)", task, org, project, status, owner, role);
		UUID agent = UUID.randomUUID();
		UUID version = UUID.randomUUID();
		execute("INSERT INTO brain.agent_definitions (id, organization_id, key, name, approver_job_role_id, created_by) "
				+ "VALUES (?, ?, 'CUSTOM_CODER', 'Coder', ?, ?)", agent, org, role, owner);
		execute("INSERT INTO brain.agent_definition_versions (id, organization_id, agent_id, version, role_prompt, "
				+ "allowed_tools, provider, model, output_kind, created_by) VALUES (?, ?, ?, 1, 'P', ARRAY['list_tasks'], "
				+ "'groq', 'm', 'CODE_CHANGE', ?)", version, org, agent, owner);
		UUID run = UUID.randomUUID();
		execute("INSERT INTO brain.ai_runs (id, organization_id, project_id, run_type, status, task_id, agent_version_id, "
				+ "contract_version, previous_task_status, requested_by) VALUES (?, ?, ?, 'AGENT', 'SUCCEEDED', ?, ?, 1, "
				+ "'TODO', ?)", run, org, project, task, version, owner);
		UUID repo = UUID.randomUUID();
		execute("INSERT INTO brain.project_repositories (id, organization_id, project_id, github_owner, github_repo, "
				+ "github_repo_id, installation_id, default_branch, linked_by) VALUES (?, ?, ?, ?, 'shop', ?, 7, 'main', ?)",
				repo, org, project, repoOwner, Math.abs(repoOwner.hashCode()) + 1L, owner);
		execute("INSERT INTO brain.task_pull_requests (id, organization_id, project_id, task_id, repository_id, branch, "
				+ "number, url, state, head_sha, approved_sha) VALUES (?, ?, ?, ?, ?, 'pb/abc-login', 5, "
				+ "'https://github.com/acme/shop/pull/5', 'OPEN', ?, ?)", UUID.randomUUID(), org, project, task, repo, head,
				approved);
		return new Seed(owner, org, task, run, repoOwner);
	}

	private static void needsTesting(Seed s) throws Exception {
		execute("INSERT INTO brain.task_contracts (id, organization_id, project_id, task_id, version, goal, "
				+ "acceptance_criteria, output_kind, checks, created_by) SELECT ?, organization_id, project_id, id, 1, "
				+ "'Add login', '[\"Works\"]'::jsonb, 'CODE_CHANGE', ARRAY[]::text[], ? FROM brain.tasks WHERE id = ?",
				UUID.randomUUID(), s.owner, s.task);
	}

	private static void openRound(Seed s, String sha) throws Exception {
		execute("INSERT INTO brain.test_rounds (id, organization_id, project_id, task_id, round_number, status, "
				+ "tested_sha, start_sha) SELECT ?, organization_id, project_id, id, 1, 'OPEN', ?, ? FROM brain.tasks "
				+ "WHERE id = ?", UUID.randomUUID(), sha, sha, s.task);
	}

	private static void pullIs(Seed s, String state, boolean merged, String head) {
		GITHUB.on("GET", "/repos/" + s.repoOwner + "/shop/pulls/5", 200,
				"{\"number\":5,\"html_url\":\"https://github.com/" + s.repoOwner + "/shop/pull/5\",\"state\":\"" + state
						+ "\",\"merged\":" + merged + ",\"draft\":false,\"head\":{\"sha\":\"" + head
						+ "\"},\"merge_commit_sha\":" + (merged ? "\"merge99\"" : "null") + ",\"node_id\":\"PR_5\"}");
	}

	private static String taskStatus(Seed s) throws Exception {
		return text("SELECT status FROM brain.tasks WHERE id = ?", s.task);
	}

	private static String text(String sql, UUID param) throws Exception {
		try (var admin = adminConnection(); var statement = admin.prepareStatement(sql)) {
			statement.setObject(1, param);
			try (var rows = statement.executeQuery()) {
				rows.next();
				return rows.getString(1);
			}
		}
	}

	@TestConfiguration
	static class Events {

		final List<TaskDeliveredEvent> delivered = new CopyOnWriteArrayList<>();

		@EventListener
		void on(TaskDeliveredEvent event) {
			delivered.add(event);
		}

	}

}
