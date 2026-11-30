package com.projectbrain.support;

import java.nio.charset.StandardCharsets;
import java.security.MessageDigest;
import java.util.UUID;
import java.util.concurrent.atomic.AtomicLong;

/** A queued coding run on a linked repository with an open pull request and a fresh worker ticket. */
public final class CodingRunSeed extends TeamApiTestBase {

	private static final AtomicLong REPO_IDS = new AtomicLong();

	private CodingRunSeed() {
	}

	public record Run(UUID id, UUID org, UUID owner, UUID task, String ticket, long repoId) {
	}

	/** A queued coding run on a linked repository with an open pull request and a fresh ticket. */
	public static Run codingRun() throws Exception {
		UUID owner = seedProfile();
		UUID org = seedOrg(owner);
		execute("INSERT INTO brain.organization_budgets (organization_id) VALUES (?)", org);
		UUID role = seedJobRole(org, "Backend", true);
		UUID project = seedProject(org, owner, "ACTIVE");
		UUID task = UUID.randomUUID();
		execute("INSERT INTO brain.tasks (id, organization_id, project_id, title, status, created_by, "
				+ "responsible_job_role_id) VALUES (?, ?, ?, 'Add login', 'IN_PROGRESS', ?, ?)", task, org, project, owner,
				role);
		execute("INSERT INTO brain.task_contracts (id, organization_id, project_id, task_id, version, goal, "
				+ "acceptance_criteria, output_kind, checks, created_by) VALUES (?, ?, ?, ?, 1, 'Add login', "
				+ "'[\"Works\"]'::jsonb, 'CODE_CHANGE', ARRAY[]::text[], ?)", UUID.randomUUID(), org, project, task, owner);
		UUID agent = UUID.randomUUID();
		UUID version = UUID.randomUUID();
		execute("INSERT INTO brain.agent_definitions (id, organization_id, key, name, approver_job_role_id, created_by) "
				+ "VALUES (?, ?, 'CUSTOM_CODER', 'Coder', ?, ?)", agent, org, role, owner);
		execute("INSERT INTO brain.agent_definition_versions (id, organization_id, agent_id, version, role_prompt, "
				+ "playbook, allowed_tools, provider, model, max_steps, output_kind, created_by) VALUES (?, ?, ?, 1, "
				+ "'Write code.', 'Small steps.', ARRAY['list_tasks'], 'groq', 'cheap', 20, 'CODE_CHANGE', ?)", version,
				org, agent, owner);
		UUID run = UUID.randomUUID();
		execute("INSERT INTO brain.ai_runs (id, organization_id, project_id, run_type, status, task_id, agent_version_id, "
				+ "contract_version, previous_task_status, requested_by, provider, model) VALUES (?, ?, ?, 'AGENT', 'QUEUED', "
				+ "?, ?, 1, 'TODO', ?, 'groq', 'cheap')", run, org, project, task, version, owner);
		UUID repo = UUID.randomUUID();
		// A fresh repository id per run, so installation tokens cached by earlier tests are not reused.
		long repoId = 1000 + REPO_IDS.incrementAndGet();
		execute("INSERT INTO brain.project_repositories (id, organization_id, project_id, github_owner, github_repo, "
				+ "github_repo_id, installation_id, default_branch, linked_by) VALUES (?, ?, ?, 'acme', 'shop', ?, 7, "
				+ "'main', ?)", repo, org, project, repoId, owner);
		execute("INSERT INTO brain.task_pull_requests (id, organization_id, project_id, task_id, repository_id, branch, "
				+ "number, url, state, head_sha) VALUES (?, ?, ?, ?, ?, 'pb/abc-login', 5, "
				+ "'https://github.com/acme/shop/pull/5', 'OPEN', 'start1')", UUID.randomUUID(), org, project, task, repo);
		String ticket = "ticket-" + UUID.randomUUID();
		execute("INSERT INTO brain.worker_tickets (id, organization_id, ai_run_id, ticket_hash, expires_at) "
				+ "VALUES (?, ?, ?, ?, now() + interval '2 minutes')", UUID.randomUUID(), org, run,
				MessageDigest.getInstance("SHA-256").digest(ticket.getBytes(StandardCharsets.UTF_8)));
		return new Run(run, org, owner, task, ticket, repoId);
	}

}
