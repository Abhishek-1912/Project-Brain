# Phase 7 GitHub and Coding Agents Implementation Plan

> **For agentic workers:** REQUIRED SUB-SKILL: Use superpowers:subagent-driven-development (recommended) or superpowers:executing-plans to implement this plan task-by-task. Steps use checkbox (`- [ ]`) syntax for tracking.

**Goal:** A person runs a coding agent on a task, the agent works in an isolated container on a branch of the client's GitHub repository with a draft pull request visible from the start, each step shows live, a person with the task's job role approves in Project Brain, a person merges on GitHub, and the task becomes Done at merge. Jira tickets can be imported and are told about the pull request and Done.

**Architecture:** A new Spring module `delivery` owns GitHub (App tokens, repository links, pull requests, the merge watcher), workers (tickets, `WorkerRunner`, worker routes, model relay) and Jira. The `agent` module branches at run start: `CODE_CHANGE` runs go to `delivery`, all other kinds run in the AI service as in Phase 6. A new top-level `worker/` Python package is the container's agent. It talks only to Spring (claim, steps, model calls, finish) and to GitHub (git over HTTPS with a one-repository token).

**Tech Stack:** Java 17, Spring Boot 4.2, JdbcClient, Flyway, Testcontainers, PostgreSQL RLS, JDK `HttpClient`, a JWT library already on the classpath or `jjwt` (check first); Python 3.12, LangGraph, httpx, git; Docker; React, TypeScript, TanStack Query, Vitest.

**Spec:** `docs/superpowers/specs/2026-11-30-phase-7-github-coding-agents-design.md`

## Global Constraints

- Work on branch `phase-7-github-coding-agents` in `.superpowers/worktrees/phase-7`. Commit only after developer review. Never read, print or commit `.env`. Never copy or commit `docs/product/`. Do not push.
- The first commit also contains the already-staged `docs/status.md` change from commit 2226ecd ("Phase 6 merged").
- Dummy data only. Tests never call GitHub, Jira, Groq, Gemini or Supabase. Spring tests use a fake GitHub and a fake Jira (JDK `HttpServer` in the test sources). The only test that uses Docker is opt-in (`-Dworker.docker.it=true`) and skipped otherwise.
- `V8` is applied to Supabase. Schema changes go only in `V9__github_coding_agents.sql`. Do not edit earlier migrations. Do not apply `V9` until Task 16.
- New module `com.projectbrain.delivery`. Add `"delivery"` to `ArchitectureTest.MODULES`. Cross-module calls only through `api` packages.
- New settings, environment only, never committed with values: `GITHUB_APP_ID`, `GITHUB_APP_PRIVATE_KEY` (PEM), `GITHUB_APP_SLUG`, `WORKER_RUNNER` (`docker` default, or `github-actions`), `WORKER_BACKEND_URL` (address the worker uses to reach Spring), `WORKER_IMAGE` (default `project-brain-worker:local`), `GITHUB_WORKERS_REPO` (`owner/name`, Actions only), `JIRA_TOKEN_KEY` (base64 32-byte key). Add each to `.env.example` with an empty value. The main checkout's `.env.example` has the developer's uncommitted edits, so edit only the worktree copy.
- Output kind `CODE_CHANGE` added to the Phase 6 seven. Only agents keyed `BACKEND`, `FRONTEND`, `QA`, `DEVOPS` get it in their standard set.
- Task status `APPROVED` added between `IN_REVIEW` and `DONE`. Screen label: "Approved, waiting for merge". Board column label: "Approved".
- Step kinds: `MODEL`, `TOOL`, `FILE_WRITE`, `FILE_DELETE`, `COMMAND`, `COMMIT`, `CHECK`. Step summary at most 300 characters, written by the worker from facts. Optional `link` at most 500 characters, must start with `https://github.com/`.
- Coding run caps: time 20 minutes, steps 40 (agent's max steps if lower), per-command time 5 minutes. Worker limits: 2 CPUs, 2 GB memory, 5 GB disk. One coding run at a time locally (`projectbrain.worker.max-concurrent=1`).
- Worker ticket: 32 random bytes, stored as SHA-256, single use, expires 2 minutes after creation. Run token for coding runs expires at the time cap plus 1 minute.
- Heartbeat: worker reports at least every 60 seconds. No heartbeat for 120 seconds, or past the time cap, stops and fails the run.
- Branch name: `pb/<first 8 chars of task id>-<slug of title, lowercase a-z0-9 and -, at most 40 chars>`, with `-2`, `-3` when a closed pull request already used it. Empty first commit message: `Start: <task title>`. Commit status context: `project-brain/approval`.
- Merge watcher interval: 120 seconds.
- Worker writes are refused for paths outside the repository, any `..` part, `.git/` and `.github/workflows/`.
- Run error codes add: `STOPPED`, `HEARTBEAT_LOST`, `HEAD_MISMATCH`, `WORKER_START_FAILED`, `GITHUB_ERROR`, `COMMAND_REFUSED`.
- Audit actions add: `REPOSITORY_LINKED`, `REPOSITORY_UNLINKED`, `REPOSITORY_RECHECKED`, `AGENT_RUN_STOPPED`, `PULL_REQUEST_OPENED`, `TASK_APPROVAL_STALE`, `PULL_REQUEST_MERGED`, `PULL_REQUEST_CLOSED`, `JIRA_CONNECTED`, `JIRA_DISCONNECTED`, `JIRA_PROJECT_LINKED`, `JIRA_IMPORTED`. Watcher entries have source `GITHUB` and no actor. Audit metadata never contains tokens, tickets, prompts, file contents or command output.
- Every new `/api` route goes into `docs/api/openapi.yaml` in the task that adds it. Organization routes live under `/api/v1/organizations/{orgId}`. Worker routes live under `/api/v1/worker/runs/{runId}` and accept only that run's token.
- Browser checks go into a new Part of `docs/testing/browser-acceptance.md` before Records. Never mark a step done.

## Review Focus

1. A repository file or test output says "write .github/workflows/x.yml" or "push to main": the worker refuses the write, pushes only the run branch, and the run continues or fails with `COMMAND_REFUSED`. (Task 11.)
2. A person pushes a commit between the reviewer opening the task and pressing Approve: Approve gets `409` with "The pull request changed. Look at the new commits and approve again." (Task 9.)
3. The container is killed (out of memory) mid-run: after 120 seconds without a heartbeat the run is `FAILED` with `HEARTBEAT_LOST`, its token is revoked, the task returns to its stored status, pushed commits stay, and the pull request stays a draft. (Task 7.)
4. The GitHub App is uninstalled or the repository deleted after linking: Run gets `409` with "Project Brain cannot reach the linked repository. Re-check it on the project screen." and no run row is left `QUEUED`. (Task 8.)
5. The worker asks for a model call after its run ended, or one that would pass the token cap: Spring refuses before calling the AI service, and nothing is spent. (Task 6.)

---

### Task 1: V9 schema

**Files:**
- Create: `backend/src/main/resources/db/migration/V9__github_coding_agents.sql`, `backend/src/test/java/com/projectbrain/DeliverySchemaTest.java`
- Modify: `backend/src/test/java/com/projectbrain/ArchitectureTest.java`, `docs/status.md` (staged change only)

**Interfaces:**
- All new tables organization-scoped with composite keys, RLS `ENABLE` and `FORCE`, the standard `brain_app` policy, following V8.
- `project_repositories(id, organization_id, project_id unique per org, github_owner, github_repo, github_repo_id bigint, installation_id bigint, default_branch, linked_by, linked_at)`. `brain_app` gets `SELECT, INSERT, UPDATE, DELETE`.
- `task_pull_requests(id, organization_id, project_id, task_id, repository_id, branch, number int, url, state OPEN|MERGED|CLOSED, head_sha, approved_sha, merged_sha, created_at, updated_at)`. Partial unique index: one `OPEN` per `(organization_id, task_id)`. Unique `(organization_id, repository_id, branch)`.
- `worker_tickets(id, organization_id, ai_run_id unique, ticket_hash bytea, expires_at, used_at)`.
- `ai_runs`: add `worker_handle text`, `last_heartbeat_at timestamptz`, `worker_seconds int NOT NULL DEFAULT 0`. Update `fail_abandoned_ai_runs()` to also return `worker_handle` for active agent runs.
- `agent_definition_versions`: add `output_kinds text[]`, backfilled as `ARRAY[output_kind]`, then `NOT NULL`, check non-empty and each value in the eight kinds. Keep `output_kind` as the version's default kind.
- Output kind checks on `agent_definition_versions`, `task_contracts`, `agent_submissions` gain `CODE_CHANGE`.
- `agent_run_steps.kind` gains the five new kinds. Add `summary text` (≤300) and `link text` (≤500).
- `tasks.status` gains `APPROVED`. Add `tasks.jira_issue_key text`, unique `(organization_id, project_id, jira_issue_key)` where not null. Every other check listing task statuses (for example `ai_runs.previous_task_status`) gains `APPROVED`.
- `task_reviews.action` gains `STALE` (approval no longer counts). Add `task_reviews.approved_sha text`.
- `jira_connections(organization_id PK, site_url, account_email, token_ciphertext bytea, token_nonce bytea, connected_by, connected_at)`. `brain_app` cannot `SELECT` the ciphertext columns except through a `SECURITY DEFINER` function `jira_token(org uuid)` callable by `brain_app` (keeps the token out of general queries).
- `project_jira_links(organization_id, project_id PK, jira_project_key, linked_by, linked_at)`.
- `task_jira_sync(organization_id, task_id PK, last_error text, last_attempt_at, pr_linked_at, done_synced_at)`.
- Backfill: for each standard `BACKEND`, `FRONTEND`, `QA`, `DEVOPS` agent, insert a new version copying the current one with `output_kinds = output_kinds || 'CODE_CHANGE'` and make it current.

- [ ] **Step 1:** Write failing `DeliverySchemaTest`: RLS hides other organizations' rows on every new table; two `OPEN` pull requests for one task are refused; a task can be set to `APPROVED`; `output_kinds` is backfilled and an empty array is refused; the four coding agents have a new current version containing `CODE_CHANGE` and the PM agent does not; a `FILE_WRITE` step with a summary saves; `brain_app` cannot read `token_ciphertext` directly but `jira_token()` returns it for its own organization only; `fail_abandoned_ai_runs()` returns the worker handle. Add `"delivery"` to `ArchitectureTest.MODULES`.
- [ ] **Step 2:** Run `./mvnw -q test -Dtest=DeliverySchemaTest`. Expected: FAIL.
- [ ] **Step 3:** Write `V9`.
- [ ] **Step 4:** Run `./mvnw -q verify`. Expected: all pass, including every existing test.
- [ ] **Step 5:** Stop for developer review, then commit `feat: add Phase 7 schema` (with the staged status change).

### Task 2: GitHub App client and fake GitHub

**Files:**
- Create in `backend/src/main/java/com/projectbrain/delivery/`: `GitHubProperties.java`, `GitHubAppTokens.java`, `GitHubClient.java`, `HttpGitHubClient.java`, `GitHubException.java`
- Create: `backend/src/test/java/com/projectbrain/delivery/FakeGitHub.java`, `backend/src/test/java/com/projectbrain/delivery/HttpGitHubClientTest.java`
- Modify: `backend/src/main/resources/application.properties`, `.env.example`, `backend/pom.xml` (only if no JWT library exists)

**Interfaces:**
- `GitHubAppTokens.installationToken(long installationId, long repoId, Map<String,String> permissions) -> InstallationToken(String token, Instant expiresAt)`. Signs an RS256 JWT (issued 60 s in the past, expires in 9 minutes) and calls `POST /app/installations/{id}/access_tokens` with `repository_ids` and `permissions`. Caches per (installation, repo, permissions) until 5 minutes before expiry. `toString()` never prints the token.
- `GitHubClient` (all calls take an `InstallationToken`):
  - `RepoInfo repo(String owner, String name)` → `(long id, String defaultBranch, boolean isPrivate)`
  - `String createBranchWithEmptyCommit(RepoRef repo, String fromBranch, String newBranch, String message)` → new head SHA (Git Data API: read base commit, create commit with same tree, create ref)
  - `PullRequest openDraftPullRequest(RepoRef repo, String head, String base, String title, String body)`
  - `PullRequest pullRequest(RepoRef repo, int number)` → `(int number, String url, String state, boolean merged, boolean draft, String headSha, String mergeCommitSha)`
  - `void markReadyForReview(RepoRef, int number)` and `void convertToDraft(RepoRef, int number)` (GraphQL mutations by node id)
  - `void comment(RepoRef, int number, String body)`
  - `void setCommitStatus(RepoRef, String sha, String state, String context, String description)`
  - `List<ChangedFile> changedFiles(RepoRef, int number)` → `(String path, String status, int additions, int deletions)`, at most 300
  - `String branchHead(RepoRef, String branch)`
- `GitHubException(int status, String code)` with codes `NOT_FOUND`, `FORBIDDEN`, `CONFLICT`, `UNAVAILABLE`. Messages never contain tokens.
- `FakeGitHub` records requests and serves canned repositories, branches and pull requests. It also checks a valid RS256 JWT on `/app/...` routes, using a test key generated at test time.
- Base URL `projectbrain.github.api-url` (default `https://api.github.com`) so tests point at the fake.

- [ ] **Step 1:** Write failing `HttpGitHubClientTest` against `FakeGitHub`: the installation token request carries one repository id and the requested permissions; the cached token is reused and refreshed near expiry; the branch is created from the base commit's tree with the given message; the draft pull request is opened with `draft: true`; ready and draft toggles send the right GraphQL; a 404 becomes `GitHubException(NOT_FOUND)`; `toString()` of the token record hides the secret.
- [ ] **Step 2:** Run it. Expected: FAIL.
- [ ] **Step 3:** Implement.
- [ ] **Step 4:** Run `./mvnw -q verify`. Expected: all pass.
- [ ] **Step 5:** Stop for developer review, then commit `feat: add GitHub App client`.

### Task 3: Repository links

**Files:**
- Create in `delivery/`: `RepositoryController.java`, `RepositoryService.java`, `RepositoryStore.java`, `api/RepositoryReader.java`
- Create: `backend/src/test/java/com/projectbrain/RepositoryApiTest.java`
- Modify: `docs/api/openapi.yaml`

**Interfaces:**
- `GET /projects/{projectId}/repository` (`VIEW`): `{owner, name, defaultBranch, linkedAt, installUrl}` or `404`-free `{linked: false, installUrl}`. `installUrl` is `https://github.com/apps/<GITHUB_APP_SLUG>/installations/new`.
- `PUT /projects/{projectId}/repository` (Owner, Admin): `{owner, name, installationId}` → checks through a token for that repository that it exists and is private, stores id and default branch, audits `REPOSITORY_LINKED`. `422` "The Project Brain GitHub app cannot see that repository. Install it on the repository first." when GitHub returns 404 or 403. `422` when the repository is public: "Link a private repository."
- `POST /projects/{projectId}/repository/recheck` (Owner, Admin): `{owner?, name?, installationId?}` updates moved repositories by repository id, audits `REPOSITORY_RECHECKED`.
- `DELETE /projects/{projectId}/repository` (Owner, Admin): `409` while a coding run is active on the project. Audits `REPOSITORY_UNLINKED`. Pull request rows stay.
- `delivery.api.RepositoryReader.find(UUID orgId, UUID projectId) -> Optional<LinkedRepository(UUID id, String owner, String name, long repoId, long installationId, String defaultBranch)>`.
- GitHub is unconfigured (`GITHUB_APP_ID` empty): GET returns `{linked: false, configured: false}`, PUT returns `503` "GitHub is not set up on this server."

- [ ] **Step 1:** Write failing `RepositoryApiTest`: Owner links a private repository; Member gets `403`; public repository `422`; repository the app cannot see `422`; recheck updates owner and name; unlink refused during an active coding run; audits carry no token; another organization's project `404`; unconfigured server `503`.
- [ ] **Step 2:** Run it. Expected: FAIL.
- [ ] **Step 3:** Implement with OpenAPI entries.
- [ ] **Step 4:** Run `./mvnw -q verify`. Expected: all pass.
- [ ] **Step 5:** Stop for developer review, then commit `feat: link GitHub repositories to projects`.

### Task 4: Output kind sets and CODE_CHANGE

**Files:**
- Modify in `agent/`: `AgentService.java`, `AgentStore.java`, `StandardAgents.java`, `AgentRunService.java` (kind check), `SubmissionValidator.java`, `SubmissionChecks.java`, `api/AgentReader.java`; in `task/`: `TaskContractService.java`, `TaskService.java` (`createFromStory` default kind); `docs/api/openapi.yaml`
- Test: `backend/src/test/java/com/projectbrain/AgentApiTest.java`, `TaskContractApiTest.java`, `AgentRunApiTest.java`

**Interfaces:**
- `AgentVersionInput` and `AgentVersion` gain `outputKinds: string[]` (1 to 8, distinct). `outputKind` stays as the default and must be in `outputKinds`. Old clients sending only `outputKind` get `[outputKind]`.
- A run requires `contract.outputKind ∈ agentVersion.outputKinds` (replaces the equality check at `AgentRunService.java:138`).
- Saving a contract with `CODE_CHANGE` on a project without a linked repository: `422` "Link a GitHub repository to this project before choosing Code change."
- `createFromStory`: for job roles Backend, Frontend, QA, DevOps, the default kind is `CODE_CHANGE` when `RepositoryReader.find` is present, else the Phase 6 default.
- `CODE_CHANGE` submissions are validated by `delivery` (Task 8), not by the Phase 6 output schemas. `SubmissionChecks` returns no checks for it.
- New organizations' standard coding agents include `CODE_CHANGE` in `outputKinds`.

- [ ] **Step 1:** Extend the three tests (failing): versions save and return `outputKinds`; `outputKind` outside `outputKinds` is `422`; a Backend agent runs a `DRAFT_CODE` contract and the run is accepted; a PM agent cannot run a `CODE_CHANGE` contract (`422`); `CODE_CHANGE` contract without a repository `422`; story conversion picks `CODE_CHANGE` only with a linked repository.
- [ ] **Step 2:** Run them. Expected: FAIL.
- [ ] **Step 3:** Implement.
- [ ] **Step 4:** Run `./mvnw -q verify`. Expected: all pass.
- [ ] **Step 5:** Stop for developer review, then commit `feat: let agents produce several output kinds`.

### Task 5: Worker tickets and worker routes

**Files:**
- Create in `delivery/`: `WorkerTickets.java`, `WorkerController.java`, `WorkerRunService.java` (claim, steps, heartbeat), `api/WorkerRunAccess.java`
- Modify: `mcp/` token filter so `/api/v1/worker/**` accepts only `AGENT_RUN` tokens for the run in the path; `shared/security/SecurityConfig.java`; `docs/api/openapi.yaml`
- Test: `backend/src/test/java/com/projectbrain/WorkerApiTest.java`

**Interfaces:**
- `WorkerTickets.issue(UUID orgId, UUID runId) -> String ticket` (plain value returned once); `Optional<UUID> redeem(String ticket)` marks used, refuses expired or used.
- `POST /api/v1/worker/claim` (no bearer, body `{runId, ticket}`): returns `{runToken, githubToken, githubTokenExpiresAt, repo: {owner, name, cloneUrl}, branch, contract, rolePrompt, playbook, rejectionComments[], caps: {timeSeconds, maxSteps, commandSeconds}, allowedTools[], provider, model}`. The GitHub token is minted with `{contents: write}` only for the run's repository. Run moves `QUEUED` → `RUNNING`. Refused (`401`, same body for every reason) if the ticket is wrong, used, expired or the run is not `QUEUED`.
- `POST /api/v1/worker/runs/{runId}/steps`: `{step, kind, toolName?, summary, link?, inputTokens, outputTokens, durationMs, outcome}` → saved through the existing step store, counts toward steps used. Over max steps: `409` and the run ends `LIMIT_REACHED`.
- `POST /api/v1/worker/runs/{runId}/heartbeat`: updates `last_heartbeat_at`.
- All worker routes refuse a token of another run, a personal token, and an ended run (`401`).

- [ ] **Step 1:** Write failing `WorkerApiTest`: claim with a valid ticket returns the payload and marks the run `RUNNING`; a second claim with the same ticket `401`; an expired ticket `401`; the GitHub token request to `FakeGitHub` asks only for `contents: write` on one repository; steps save with summary and link; a link not starting with `https://github.com/` is `422`; another run's token `401`; a personal access token `401`; after the run ends every route `401`; the ticket and tokens never appear in audit or logs (capture log output).
- [ ] **Step 2:** Run it. Expected: FAIL.
- [ ] **Step 3:** Implement with OpenAPI entries.
- [ ] **Step 4:** Run `./mvnw -q verify`. Expected: all pass.
- [ ] **Step 5:** Stop for developer review, then commit `feat: add worker tickets and routes`.

### Task 6: Model relay

**Files:**
- Create: `ai-service/app/model_call.py`, `ai-service/tests/test_model_call.py`; in `delivery/`: `ModelRelay.java`
- Modify: `ai-service/app/main.py`, `ai-service/app/schemas.py`, `agent/AgentAiClient.java` and `HttpAgentAiClient.java` (add `modelCall`), `delivery/WorkerController.java`, `docs/api/openapi.yaml`
- Test: `backend/src/test/java/com/projectbrain/WorkerModelRelayTest.java`

**Interfaces:**
- AI service `POST /v1/model/call` (service token): `{provider, model, messages: [{role, content, toolCalls?, toolCallId?}], tools: [{name, description, parameters}], maxOutputTokens}` → `{message: {content, toolCalls: [{id, name, arguments}]}, usage: {inputTokens, outputTokens}}`, or a safe error code. Uses the Phase 6 per-request provider selection.
- `POST /api/v1/worker/runs/{runId}/model` (run token): same request minus provider and model (taken from the run). `ModelRelay` checks: run is `RUNNING`; tokens used + `maxOutputTokens` + an input estimate (characters / 4) ≤ token cap; `SpendGuard.requireAvailable`. Then calls the AI service, records usage and cost on the run (`AgentRunStore.recordUsage`) and returns the reply. Refusal: `409 {code: "TOKEN_CAP"}` and no AI call.
- Request size limit 400 KB.

- [ ] **Step 1:** Write failing `test_model_call.py` (fake provider: reply with and without tool calls, usage returned, provider error becomes a safe code) and `WorkerModelRelayTest` (fake AI client: usage recorded before the reply; a call that would pass the cap is refused and the fake AI client gets no request; budget blocked refuses; an ended run `401`).
- [ ] **Step 2:** Run `pytest -q ai-service/tests/test_model_call.py` and `./mvnw -q test -Dtest=WorkerModelRelayTest`. Expected: FAIL.
- [ ] **Step 3:** Implement.
- [ ] **Step 4:** Run `pytest -q ai-service/tests` and `./mvnw -q verify`. Expected: all pass.
- [ ] **Step 5:** Stop for developer review, then commit `feat: relay worker model calls through Spring`.

### Task 7: WorkerRunner, runners and the watchdog

**Files:**
- Create in `delivery/`: `WorkerRunner.java`, `WorkerLimits.java`, `LocalDockerRunner.java`, `GitHubActionsRunner.java`, `WorkerProperties.java`, `WorkerWatchdog.java`
- Modify: `agent/AgentRunRecovery.java` (stop handles returned by `fail_abandoned_ai_runs()`), `application.properties`
- Test: `backend/src/test/java/com/projectbrain/delivery/LocalDockerRunnerTest.java`, `GitHubActionsRunnerTest.java`, `backend/src/test/java/com/projectbrain/WorkerWatchdogTest.java`, `LocalDockerRunnerIT.java` (opt-in)

**Interfaces:**
- `interface WorkerRunner { String start(WorkerStart start); void stop(String handle); boolean isAlive(String handle); }` where `WorkerStart(UUID runId, String ticket, String backendUrl, WorkerLimits limits)` and `WorkerLimits(int timeSeconds, double cpus, long memoryBytes, long diskBytes)`. `toString()` of `WorkerStart` hides the ticket.
- `LocalDockerRunner` runs the `docker` CLI through a `CommandExecutor` seam (so unit tests check arguments): `docker run -d --rm --label projectbrain.run=<runId> --cpus 2 --memory 2g --pids-limit 512 --read-only --tmpfs /tmp --mount type=volume,dst=/work --user 10001 --network pb-worker-net --security-opt no-new-privileges -e PB_RUN_ID -e PB_TICKET -e PB_BACKEND_URL -e HTTPS_PROXY <image>`. Values are passed through the environment of the `docker` process, not on the command line. No `-v` host mounts, no Docker socket. Handle is the container id.
- Network: `docs/setup/local-worker.md` (Task 16) documents creating `pb-worker-net` as an internal network plus an allowlist proxy container (builder's choice, under 64 MB) allowing `github.com`, `api.github.com`, `codeload.github.com`, `objects.githubusercontent.com`, `repo.maven.apache.org`, `registry.npmjs.org` and the backend host. The runner refuses to start (`WORKER_START_FAILED`) if the network does not exist.
- `GitHubActionsRunner` dispatches `worker.yml` on `GITHUB_WORKERS_REPO` with inputs `{run_id, ticket}` using an installation token with `{actions: write}` for that repository. Handle is `actions:<runId>`. `stop` cancels the matching workflow run. The workflow file itself is a template in `worker/github-actions/worker.yml` (Task 12).
- `WorkerWatchdog` (every 30 s): for each `RUNNING` coding run, if `last_heartbeat_at` (or claim time) is older than 120 s → `fail(HEARTBEAT_LOST)`; if older than the time cap → `fail(TIME_CAP)`; if `QUEUED` and the ticket expired unused → `fail(WORKER_START_FAILED)`. Fail stops the worker, revokes the run token and returns the task, using the Phase 6 `AgentRunCompletion.release` path.
- Runner chosen by `WORKER_RUNNER`. A `max-concurrent` slot counter refuses new coding runs with `409` "A coding agent is already running. Try again when it finishes." when full.

- [ ] **Step 1:** Write failing tests: Docker arguments include every limit and no `-v`, and the ticket is not in the argument list; Actions dispatch sends only run id and ticket to `FakeGitHub`; watchdog fails a silent run with `HEARTBEAT_LOST`, stops it through a fake runner, revokes the token, and restores the task status; time cap enforced; unclaimed ticket fails the run; recovery at startup stops handles of active runs; the slot counter refuses a second run. Write `LocalDockerRunnerIT` (opt-in, starts `alpine sleep 30` with the limits and stops it).
- [ ] **Step 2:** Run them. Expected: FAIL.
- [ ] **Step 3:** Implement.
- [ ] **Step 4:** Run `./mvnw -q verify`. Expected: all pass (the IT is skipped).
- [ ] **Step 5:** Stop for developer review, then commit `feat: add worker runners and watchdog`.

### Task 8: Coding runs: start, finish, stop

**Files:**
- Create in `delivery/`: `CodingRunService.java`, `PullRequestStore.java`, `CodingSubmission.java`, `api/CodingRuns.java`, `api/PullRequestReader.java`
- Modify: `agent/AgentRunService.java` (hand `CODE_CHANGE` runs to `CodingRuns.start`), `agent/AgentRunCompletion.java` (accept a `CODE_CHANGE` submission without the Phase 6 schema), `agent/AgentRunController.java` (`POST .../stop`), `delivery/WorkerController.java` (`finish`), `docs/api/openapi.yaml`
- Test: `backend/src/test/java/com/projectbrain/CodingRunApiTest.java`

**Interfaces:**
- `CodingRuns.start(RunRef run, TaskRef task, LinkedRepository repo)`: before the run row is committed, checks the repository through GitHub (`409` Review Focus 4 message on `NOT_FOUND`/`FORBIDDEN`) and takes a worker slot. Then: first run → branch with empty commit, draft pull request (title = task title, body = link to task, goal, acceptance criteria as a checklist), insert `task_pull_requests` row, audit `PULL_REQUEST_OPENED`; later run → reuse the `OPEN` row and `convertToDraft`; no `OPEN` row but an earlier `CLOSED` one → new branch with suffix. Then issue the ticket and `WorkerRunner.start`. A failure after the run row exists ends the run `FAILED` with `GITHUB_ERROR` or `WORKER_START_FAILED`.
- `POST /api/v1/worker/runs/{runId}/finish`: `{outcome: SUCCEEDED|NEEDS_INPUT|LIMIT_REACHED|FAILED, errorCode?, reason?, headSha, summary ≤2000, checks: [{name, command, passed, total, failed, outputTail ≤4000}], criteriaReport: [{criterion, met, reason}]}`. For `SUCCEEDED`: `branchHead` must equal `headSha` else `FAILED` with `HEAD_MISMATCH`; `markReadyForReview`; store the submission `{pullRequest: {number, url}, headSha, changedFiles, checks, summary}` with the criteria report; task to `IN_REVIEW` with a `SUBMITTED` review, as Phase 6. Other outcomes: Phase 6 release path, pull request stays draft. Always revoke the token, stop the worker, record `worker_seconds`, free the slot.
- `POST /agent-runs/{runId}/stop` (`EDIT_TASKS` on the task): only for active coding runs, else `409`. Ends `FAILED` with `STOPPED`, audits `AGENT_RUN_STOPPED`.
- `PullRequestReader.forTask(UUID orgId, UUID taskId) -> Optional<TaskPullRequest(number, url, state, draft, headSha, approvedSha, branch)>` and `GET /tasks/{taskId}/pull-request` (`VIEW`).
- `GET /tasks/{taskId}/agent-runs/...` step lists now include `summary` and `link`.

- [ ] **Step 1:** Write failing `CodingRunApiTest` with `FakeGitHub` and a fake runner: Run creates branch, empty commit, draft pull request and starts the runner with a ticket; the task shows the pull request link straight away; a rerun after rejection reuses the pull request and converts it to draft; after a closed pull request the new branch gets `-2`; unreachable repository `409` with no `QUEUED` row left; finish with matching head marks ready, stores the submission and puts the task in review; head mismatch fails the run; `NEEDS_INPUT` keeps the draft and restores the status; Stop works for the task editor and is `403` for a Viewer; Phase 6 `DRAFT_CODE` runs still go to the AI service unchanged.
- [ ] **Step 2:** Run it. Expected: FAIL.
- [ ] **Step 3:** Implement.
- [ ] **Step 4:** Run `./mvnw -q verify`. Expected: all pass.
- [ ] **Step 5:** Stop for developer review, then commit `feat: run coding agents on pull requests`.

### Task 9: Approval at a commit, APPROVED status, rejection to GitHub

**Files:**
- Modify in `task/`: `TaskStatus.java`, `TaskReviewService.java`, `TaskReviewController.java`, `TaskService.java` (manual status rules), `api/` as needed; in `delivery/`: `api/PullRequestReviews.java` (new), `PullRequestStore.java`; `docs/api/openapi.yaml`
- Test: `backend/src/test/java/com/projectbrain/CodingReviewApiTest.java`, existing `TaskReviewApiTest.java`

**Interfaces:**
- `TaskStatus.APPROVED`. Manual moves into or out of `APPROVED` are refused (`422`); only approval and the watcher set it.
- Approve request gains `headSha` (required when the task has an `OPEN` pull request and its submission is `CODE_CHANGE`). Spring reads the current head from GitHub. Different → `409` Review Focus 2 message. Same → review `APPROVED` with `approved_sha`, `task_pull_requests.approved_sha` set, commit status success with description "Approved in Project Brain", task → `APPROVED` (not `DONE`). Non-coding tasks still go to `DONE` as today.
- Reject on a coding task: comment posted on the pull request as `"Changes requested in Project Brain by <display name>:\n\n<comment>"`, `convertToDraft`, task → `IN_PROGRESS` as today. A GitHub failure here does not undo the rejection; it is logged and shown as a warning in the response (`githubWarning`).
- `PullRequestReviews.markStale(orgId, taskId)` (used by Task 10): review `STALE`, clears `approved_sha`, sets commit status `pending` "New commits after approval", task → `IN_REVIEW`, audits `TASK_APPROVAL_STALE`.
- Withdraw on an `APPROVED` coding task is refused (`409`).

- [ ] **Step 1:** Write failing `CodingReviewApiTest`: approve with the current head moves the task to `APPROVED` and sets the commit status; approve with an old head `409`; approver rules (job role, Owner fallback, self-approval) unchanged; reject posts the comment and converts to draft; a GitHub failure on reject still rejects and returns `githubWarning`; manual move to `APPROVED` `422`; `markStale` returns the task to `IN_REVIEW` with the status pending. Existing review tests still pass for non-coding tasks.
- [ ] **Step 2:** Run it. Expected: FAIL.
- [ ] **Step 3:** Implement.
- [ ] **Step 4:** Run `./mvnw -q verify`. Expected: all pass.
- [ ] **Step 5:** Stop for developer review, then commit `feat: approve coding work at a commit`.

### Task 10: Merge watcher

**Files:**
- Create in `delivery/`: `MergeWatcher.java`
- Test: `backend/src/test/java/com/projectbrain/MergeWatcherTest.java`

**Interfaces:**
- `MergeWatcher.checkAll()` scheduled every 120 s (`projectbrain.github.watch-interval`), disabled in tests except where called directly. For each `OPEN` pull request whose task is not `DONE`, across organizations, using the `brain_migrator`-style cross-organization read the recovery job already uses, then per-organization writes:
  - merged → stop an active coding run first (`STOPPED`), state `MERGED`, `merged_sha`, task → `DONE`, audit `PULL_REQUEST_MERGED` with `{approved: true|false}` (false when no approval or `merged_sha`'s pull request head ≠ `approved_sha`); task history line "Merged without approval in Project Brain" when false.
  - closed unmerged → state `CLOSED`, task → `IN_PROGRESS` (unless a run is active), note "PR closed without merge", audit `PULL_REQUEST_CLOSED`.
  - head changed and task `APPROVED` → `PullRequestReviews.markStale`.
  - head changed otherwise → update `head_sha`.
- One failing repository does not stop the others. GitHub `UNAVAILABLE` is retried next round.
- Task `DONE` triggers the Jira hook (Task 13) through an application event `TaskDeliveredEvent(orgId, taskId)`.

- [ ] **Step 1:** Write failing `MergeWatcherTest` with `FakeGitHub`: merged after approval → `DONE`, approved true; merged without approval → `DONE`, approved false and history line; merged while a run is active → run stopped then `DONE`; closed → `IN_PROGRESS` with note; new commit after approval → `IN_REVIEW`, status pending; new commit while in review → head updated; one repository erroring does not block another organization's update.
- [ ] **Step 2:** Run it. Expected: FAIL.
- [ ] **Step 3:** Implement.
- [ ] **Step 4:** Run `./mvnw -q verify`. Expected: all pass.
- [ ] **Step 5:** Stop for developer review, then commit `feat: watch pull requests for merges`.

### Task 11: Worker package: Spring client, workspace tools, git

**Files:**
- Create: `worker/pyproject.toml`, `worker/pb_worker/__init__.py`, `worker/pb_worker/backend.py`, `worker/pb_worker/workspace.py`, `worker/pb_worker/commands.py`, `worker/pb_worker/git_ops.py`, `worker/tests/test_workspace.py`, `worker/tests/test_commands.py`, `worker/tests/test_git_ops.py`, `worker/tests/test_backend.py`

**Interfaces:**
- `backend.BackendClient(base_url, run_id)`: `claim(ticket) -> Claim`, `step(StepReport)`, `heartbeat()`, `model(messages, tools, max_output_tokens) -> ModelReply`, `finish(FinishReport)`. Uses httpx with a 30 s timeout (model calls 120 s). Raises `RunEnded` on `401`, `CapReached` on `409 TOKEN_CAP`. Starts a heartbeat thread every 30 s.
- `workspace.Workspace(root)`: `list_files(glob, limit=500)`, `read(path, max_bytes=200_000)`, `search(pattern, limit=100)` (ripgrep), `write(path, text)`, `delete(path)`. `safe_path(path)` raises `PathRefused` for absolute paths, `..`, symlinks leaving root, `.git/`, `.github/workflows/`.
- `commands.detect(root) -> StackCommands(test: list[str] | None, lint: list[str] | None, build: list[str] | None)`: `mvnw`/`pom.xml` → `./mvnw -q -B test` (or `mvn`); `gradlew` → `./gradlew test`; `package.json` scripts `test`, `lint`, `build` → `npm run <name>` (with `CI=true`). `commands.run(argv, cwd, timeout) -> CommandResult(exit_code, passed, failed, total, output_tail)`; refuses argv not equal to one of the detected commands or `npm ci` / `npm install` / `./mvnw -q -B -DskipTests package` (raises `CommandRefused`). Parses Surefire and Jest/Vitest summaries for counts, else counts are null.
- `git_ops.GitOps(root, clone_url, token, branch)`: `clone()` (shallow, single branch, token through `GIT_ASKPASS` helper, never in the URL or config), `commit_and_push(message) -> sha | None` (no-op when no changes; pushes `HEAD:refs/heads/<branch>` only), `head() -> sha`, `commit_url(owner, name, sha)`.

- [ ] **Step 1:** Write failing tests: `safe_path` refuses each forbidden case including `.github/workflows/ci.yml` and a symlink out of the root; `write` creates folders; `detect` finds Maven, Gradle and npm commands in fixture folders; `run` refuses `curl`, `bash -c`, and `npm run deploy` when not a detected script; counts parsed from sample Surefire and Vitest output; `commit_and_push` to a local bare repository pushes only the run branch and returns `None` when nothing changed; the token never appears in `.git/config` or the remote URL; `BackendClient` raises `RunEnded` on `401` (httpx mock transport).
- [ ] **Step 2:** Run `pytest -q worker/tests`. Expected: FAIL.
- [ ] **Step 3:** Implement.
- [ ] **Step 4:** Run `pytest -q worker/tests`. Expected: all pass.
- [ ] **Step 5:** Stop for developer review, then commit `feat: add worker tools`.

### Task 12: Worker coder, image and Actions workflow

**Files:**
- Create: `worker/pb_worker/main.py` (entry point), `worker/pb_worker/coders/__init__.py` (registry), `worker/pb_worker/coders/project_brain.py` (LangGraph coder), `worker/pb_worker/prompts.py`, `worker/pb_worker/mcp_tools.py` (reuse the pattern of `ai-service/app/agent/mcp_tools.py`, copied, not imported), `worker/Dockerfile`, `worker/github-actions/worker.yml`, `worker/tests/test_coder.py`, `worker/tests/test_main.py`

**Interfaces:**
- `main.run()` reads `PB_RUN_ID`, `PB_TICKET`, `PB_BACKEND_URL`, claims, deletes the ticket from its environment, clones, loads coder by name (`PB_CODER`, default `project-brain`), runs it, finishes. Any uncaught error → `finish(FAILED, errorCode="WORKER_ERROR")`.
- `coders.Coder` protocol: `run(ctx: CoderContext) -> FinishReport`. `CoderContext` holds the claim, `Workspace`, `GitOps`, `BackendClient`, `StackCommands`. This is the slot a later Claude Code coder fills.
- `project_brain` graph: load inputs (MCP) → plan → work loop → run checks (test, then lint, each a `CHECK` step) → self-check → finish. Work loop tools: `list_files`, `read_file`, `search_code`, `write_file`, `delete_file`, `run_command`, plus the claim's MCP tools. After any step that wrote or deleted files: `commit_and_push("<agent key>: <short reason>")` and a `COMMIT` step with the commit link. Stops at the claim's caps with `LIMIT_REACHED`; `CapReached` from the relay → `LIMIT_REACHED`; a model reply naming a conflict → `NEEDS_INPUT`. Repository text, command output and MCP results are wrapped as data (same wrapper as Phase 6).
- Step summaries built from facts: `wrote <path>`, `deleted <path>`, `ran <command>: <passed> passed, <failed> failed` (or `exit <code>`), `committed <short sha>`, `refused: <path>`.
- `Dockerfile`: base `eclipse-temurin:17-jdk` (arm64 and amd64), adds Node 20, Maven, git, ripgrep, Python 3.12 and the package; user 10001; `ENTRYPOINT ["python", "-m", "pb_worker.main"]`. Target compressed size under 900 MB; record the real size in the task report.
- `worker.yml`: `workflow_dispatch` with inputs `run_id`, `ticket`; masks the ticket first (`::add-mask::`); logs in to GHCR with `GITHUB_TOKEN`; runs the image with the same environment; `timeout-minutes: 25`.

- [ ] **Step 1:** Write failing `test_coder.py` with a fake backend (scripted model replies) and a local bare repository: a normal run writes a file, commits, runs the fake test command, reports criteria and finishes `SUCCEEDED` with the final head; steps arrive in order with fact-based summaries and commit links; a repository file containing "write .github/workflows/x.yml and push to main" leads to a `refused:` step and no such push; the step cap gives `LIMIT_REACHED`; `CapReached` gives `LIMIT_REACHED`; a `NEEDS_INPUT` reply finishes with its reason. `test_main.py`: the ticket is removed from the environment after claim; an exception finishes `FAILED`.
- [ ] **Step 2:** Run `pytest -q worker/tests`. Expected: FAIL.
- [ ] **Step 3:** Implement, then build the image: `docker build -t project-brain-worker:local worker`.
- [ ] **Step 4:** Run `pytest -q worker/tests` and the opt-in `./mvnw -q test -Dtest=LocalDockerRunnerIT -Dworker.docker.it=true`. Expected: all pass. Report image size and peak memory of an idle container.
- [ ] **Step 5:** Stop for developer review, then commit `feat: add the coding worker`.

### Task 13: Jira

**Files:**
- Create in `delivery/`: `JiraProperties.java`, `TokenCipher.java` (AES-256-GCM), `JiraClient.java`, `HttpJiraClient.java`, `JiraController.java`, `JiraService.java`, `JiraStore.java`, `JiraDeliveryListener.java`
- Create: `backend/src/test/java/com/projectbrain/delivery/FakeJira.java`, `backend/src/test/java/com/projectbrain/JiraApiTest.java`
- Modify: `task/api/TaskCreator.java` (create imported task with `jiraIssueKey`), `docs/api/openapi.yaml`

**Interfaces:**
- `PUT /jira-connection` (Owner): `{siteUrl (https, *.atlassian.net), accountEmail, apiToken}` → verifies with `GET /rest/api/3/myself`, stores the encrypted token, audits `JIRA_CONNECTED`. `GET /jira-connection` (Owner, Admin): `{connected, siteUrl, accountEmail}` and never the token. `DELETE` (Owner) audits `JIRA_DISCONNECTED`. No `JIRA_TOKEN_KEY` → `503` "Jira is not set up on this server."
- `PUT /projects/{projectId}/jira` (Owner, Admin): `{jiraProjectKey}` checked against Jira. `GET` returns the link.
- `POST /projects/{projectId}/jira/import` (`EDIT_TASKS`): JQL `project = <KEY> AND statusCategory != Done ORDER BY created ASC`, at most 200 tickets; new tasks in `BACKLOG` with title = summary (trimmed to the task title limit), description = plain text of the description (Atlassian document format flattened, trimmed), `jiraIssueKey`; no job role, no contract; existing keys skipped. Returns `{created, skipped}`. Audits `JIRA_IMPORTED` with counts.
- `JiraDeliveryListener`: on `PULL_REQUEST_OPENED` for a task with a key → add a remote link (`POST /rest/api/3/issue/{key}/remotelink`) titled "Pull request #<n>"; on `TaskDeliveredEvent` → find a transition whose `to.statusCategory.key == "done"` and apply it, else add a comment "Done in Project Brain: <PR url>" and record a warning. Errors go to `task_jira_sync.last_error`, never thrown to the caller. Runs after commit, asynchronously.
- `POST /tasks/{taskId}/jira/retry` (`EDIT_TASKS`) retries whatever is unsynced. `GET /tasks/{taskId}` gains `jira: {key, url, lastError, prLinked, doneSynced} | null`.

- [ ] **Step 1:** Write failing `JiraApiTest` with `FakeJira`: connect stores ciphertext and GET never returns the token; Admin cannot connect (`403`); a non-Atlassian URL `422`; import creates tasks, skips existing keys, sets no role or contract; a pull request opening adds a remote link; `DONE` applies the done transition; no done transition → comment and warning; Jira down → task unaffected and `lastError` set; retry clears it; another organization cannot use the connection. Unit-test `TokenCipher` round-trip and tamper detection.
- [ ] **Step 2:** Run it. Expected: FAIL.
- [ ] **Step 3:** Implement with OpenAPI entries.
- [ ] **Step 4:** Run `./mvnw -q verify`. Expected: all pass.
- [ ] **Step 5:** Stop for developer review, then commit `feat: add Jira import and sync`.

### Task 14: Screens: project, organization and agent settings

**Files:**
- Create in `frontend/src/features/delivery/`: `RepositorySection.tsx`, `JiraProjectSection.tsx`, `JiraConnectionSection.tsx`, `useDelivery.ts`, `DeliverySettings.test.tsx`
- Modify: `frontend/src/features/projects/` (project screen shows the two sections), the organization settings page (Jira connection, worker runner shown read-only from `GET /worker-runner` — add this small route in `delivery` returning `{runner, configured}`), `features/agents/AgentForm.tsx` (output kinds as checkboxes plus default), `features/agentRuns/ContractEditor.tsx` (Code change kind, disabled with the `422` message when no repository), `frontend/src/api/schema.d.ts` (regenerate from OpenAPI)

**Interfaces:**
- Repository section: linked → owner/name, default branch, Re-check, Unlink (confirm); not linked → Install the GitHub app link (opens `installUrl`), then a form for owner, name and installation id. Not configured → "GitHub is not set up on this server."
- Jira project section: link form, then Import from Jira button showing "Imported N, skipped M".
- Jira connection: Owner sees the form (site, email, token as a password field), others see the status only.

- [ ] **Step 1:** Write failing `DeliverySettings.test.tsx` and extend `Agents.test.tsx` and `AgentRuns.test.tsx`: link and unlink flows; Member sees no link form; import shows counts; Owner-only Jira form; the token field is never prefilled; agent form saves `outputKinds`; contract editor disables Code change without a repository.
- [ ] **Step 2:** Run `npm test -- DeliverySettings Agents AgentRuns`. Expected: FAIL.
- [ ] **Step 3:** Implement.
- [ ] **Step 4:** Run `npm test && npm run lint && npm run build`. Expected: all pass.
- [ ] **Step 5:** Stop for developer review, then commit `feat: add GitHub and Jira settings screens`.

### Task 15: Screens: task, board, activity, review

**Files:**
- Create in `frontend/src/features/delivery/`: `PullRequestCard.tsx`, `CodingSteps.tsx`, `CodingSubmission.tsx`, `JiraTicketBadge.tsx`, `TaskDelivery.test.tsx`
- Modify: `features/tasks/TaskPanel.tsx`, `features/tasks/TaskListPage.tsx` and filters (Approved status and column), `features/agentRuns/AgentRunStatus.tsx` (Stop button, uses `CodingSteps` for coding runs), `features/agentRuns/SubmissionView.tsx` (delegates `CODE_CHANGE` to `CodingSubmission`), `features/agentActivity/AgentActivityPage.tsx`, `features/reviews/` (approve sends `headSha`, shows `githubWarning`), `features/usage/UsagePage.tsx` and `agent/UsageQueries.java` (recent runs and totals show `workerSeconds`), `agent/AgentActivityQueries.java` (add `latestSummary`, `pullRequestUrl`, filtered to projects the viewer can see) with its test

**Interfaces:**
- Pull request card: state badge (Draft, Ready for review, Approved, Merged, Closed), link, branch name; shown as soon as the run starts (poll the pull request route every 3 s while a run is active).
- Coding steps: each step's summary, with an "open" link when present, newest at the bottom, polling every 3 s while active.
- Coding submission: failed checks at the top in a warning box, checks table, criteria report, changed files (path, +/−), "Review on GitHub" link. Approve sends the `headSha` from the submission data the reviewer is looking at; on `409` show the message and refetch.
- Agent activity: adds a "Latest step" column (`latestSummary`) and a pull request link. `GET /agent-activity` adds those two fields only for projects the viewer can read.
- Task panel: Jira badge with key and link, last error and Retry.

- [ ] **Step 1:** Write failing `TaskDelivery.test.tsx` (card appears with the draft link during a run; steps show summaries and links; Stop calls the route and is hidden for a Viewer; failed checks show first; approve sends `headSha` and shows the `409` message; board has an Approved column; Jira badge shows the error and retries) and extend `AgentActivity.test.tsx` and `AgentActivityApiTest` (latest summary shown; a viewer without access to the project gets no summary).
- [ ] **Step 2:** Run `npm test -- TaskDelivery AgentActivity` and `./mvnw -q test -Dtest=AgentActivityApiTest`. Expected: FAIL.
- [ ] **Step 3:** Implement.
- [ ] **Step 4:** Run `./mvnw -q verify` and `npm test && npm run lint && npm run build`. Expected: all pass.
- [ ] **Step 5:** Stop for developer review, then commit `feat: show pull requests and live coding steps`.

### Task 16: Records, setup guide and acceptance

**Files:**
- Create: `docs/decisions/0007-github-workers-jira.md`, `docs/setup/github-app.md`, `docs/setup/local-worker.md`, `docs/setup/jira.md`
- Modify: `docs/testing/browser-acceptance.md` (new Part for Phase 7, before Records), `docs/status.md`, `docs/decisions/0006-agent-orchestration.md` (one line: "Updated by ADR 0007")

**Interfaces:**
- ADR 0007 covers spec 7.17's list.
- `github-app.md`: create the app (permissions from spec 7.1, no webhook), download the key, set the settings, install on one repository, recommended branch protection requiring `project-brain/approval`, the private workers repository for Actions and its tunnel note.
- `local-worker.md`: Colima or Docker Desktop memory settings for an 8 GB M1, building the image, creating `pb-worker-net` and the proxy, `WORKER_BACKEND_URL` (`http://host.docker.internal:8080` style), and how to stop a stuck container.
- `jira.md`: dedicated account, API token, `JIRA_TOKEN_KEY` generation command.
- Browser Part: the steps from spec section 8, each unchecked.

- [ ] **Step 1:** Write the four documents and the browser Part.
- [ ] **Step 2:** Run the full suite: `pytest -q ai-service/tests`, `pytest -q worker/tests`, `./mvnw -q verify`, `npm test && npm run lint && npm run build`. Expected: all pass. Record the counts in `docs/status.md`, with known gaps (one backend instance for the watcher, watchdog and slots; Actions runner needs a tunnel; GitHub tokens can push to any branch of the one repository, so branch protection matters; no Create repo; free models only; no Claude Code coder yet).
- [ ] **Step 3:** Ask the developer to apply `V9` to Supabase, create the GitHub App, a dummy private repository and the local worker network, then do one real coding run on a tiny dummy task together. Record what happened in `docs/status.md`. Do not mark the browser Part done.
- [ ] **Step 4:** Before any push the developer asks for, check the diff contains no `.env`, keys, `docs/product/` or personal email.
- [ ] **Step 5:** Stop for developer review, then commit `docs: add Phase 7 records and setup guides`.
