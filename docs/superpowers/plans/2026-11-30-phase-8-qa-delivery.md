# Phase 8 QA and Delivery Implementation Plan

> **For agentic workers:** REQUIRED SUB-SKILL: Use superpowers:subagent-driven-development (recommended) or superpowers:executing-plans to implement this plan task-by-task. Steps use checkbox (`- [ ]`) syntax for tracking.

**Goal:** Work that needs testing passes a testing round (QA agent plus a QA person's sign-off) before job-role review; bugs found after Done become Defect tasks; Owners sign off Releases of Done work, tagged on GitHub when a repository is linked.

**Architecture:** A new Spring module `quality` owns testing rounds, test cases and releases. The `task` module owns task type, defect fields, testing mode and every task status move, and asks `quality.api` about rounds. The `delivery` module gains a QA mode for coding runs and GitHub compare, tag and release calls. The `worker/` package gains a QA mode that may only write test files. The AI service gains one release-notes route.

**Tech Stack:** Java 17, Spring Boot 4.2, JdbcClient, Flyway, Testcontainers, PostgreSQL RLS; Python 3.12, LangGraph, httpx; React, TypeScript, TanStack Query, Vitest.

**Spec:** `docs/superpowers/specs/2026-11-30-phase-8-qa-delivery-design.md`

## Global Constraints

- Work on branch `phase-8-qa-delivery` in `.superpowers/worktrees/phase-8`. Stop for developer review before every commit. Never read, print or commit `.env`. Never copy or commit `docs/product/`. Do not push.
- Dummy data only. Tests never call GitHub, Jira, Groq, Gemini or Supabase. Use the existing `FakeGitHub` and fake Jira.
- Schema changes go only in `V10__qa_delivery.sql`, written to apply on top of `V9` in one go. Do not edit earlier migrations. Do not apply anything to Supabase.
- New module `com.projectbrain.quality`. Add `"quality"` to `ArchitectureTest.MODULES`. Cross-module calls only through `api` packages.
- Task status `IN_TESTING`, screen label "In testing", board column between In progress and In review. Like `IN_REVIEW`, it is entered and left only through review and testing actions, never by a plain status edit.
- Task type `TASK` (default) or `DEFECT`. Severity `CRITICAL`, `HIGH`, `MEDIUM`, `LOW`. Testing mode `DEFAULT`, `ON`, `OFF`. Project setting `testing_required_for_code` default `true`.
- A task requires testing when: it is a `DEFECT`; or its mode is `ON`; or its mode is `DEFAULT`, the current contract's output kind is `CODE_CHANGE` and the project setting is on.
- Round status `OPEN`, `PASSED`, `FAILED`, `CANCELLED`. Case result `PENDING`, `PASS`, `FAIL`, `SKIP`; source `AGENT` or `PERSON`. At most 50 cases per round; title ≤200 characters; steps, expected result and notes ≤4,000.
- QA sign-off approvers: `team.approvers(orgId, projectId, <id of the active job role named "QA">, latestSubmitter, allowsSelfApproval)`. No active QA job role: `409` "Add a QA job role to the organization first."
- QA run uses the organization's active agent with key `QA`, whatever the task's job role. Run mode column `ai_runs.run_mode` `DEVELOP` (default) or `QA`. A QA run never changes the task's status or the pull request's draft state.
- QA mode test paths (worker and Spring use the same rule): after normalising, the path has no `..` part and either contains a segment `test`, `tests` or `__tests__` (covers `src/test/`), or its file name matches `*.test.*`, `*.spec.*`, `*Test.java`, `*Tests.java`, `*IT.java`. `.git/` and `.github/workflows/` stay refused.
- Release name 1–80 characters, unique per project ignoring case. Notes ≤50,000 characters. Git tag name: the release name with characters outside `A-Za-z0-9._-` replaced by `-`, repeated `-` collapsed, trimmed of `-` and `.`, at most 100 characters; empty result: `release-<first 8 of release id>`.
- New run type `RELEASE_NOTES` in `ai_runs.run_type`. New run error code `QA_CHANGED_PRODUCT_CODE`.
- Audit actions add: `TASK_TESTING_STARTED`, `TEST_ROUND_PASSED`, `TEST_ROUND_FAILED`, `TEST_ROUND_CANCELLED`, `TASK_TESTING_MODE_CHANGED`, `PROJECT_TESTING_SETTING_CHANGED`, `DEFECT_REPORTED`, `RELEASE_CREATED`, `RELEASE_UPDATED`, `RELEASE_DELETED`, `RELEASE_SIGNED_OFF`, `RELEASE_GITHUB_PUBLISHED`. Metadata never holds tokens, prompts, case text or notes text.
- Every new `/api` route goes into `docs/api/openapi.yaml` in the task that adds it, under `/api/v1/organizations/{orgId}`.
- Browser checks go into a new Part of `docs/testing/browser-acceptance.md`. Never mark a step done.
- Change from the spec: the QA mode instructions live in the worker's and AI service's QA prompts, not in a new QA agent version, because agent versions are copied rows and SQL cannot read prompt files. The QA agent's own role prompt still applies.

## Review Focus

1. The QA agent writes `src/test/../main/App.java` or `src/main/AppTest.java/../App.java`: the worker refuses the write, and if a product file still reaches the branch Spring fails the run with `QA_CHANGED_PRODUCT_CODE` and fails the round. (Tasks 6 and 7.)
2. A person pushes a commit after the QA run and the QA person presses Pass with the old head: `409` "The pull request changed. Look at the new commits and test again." (Task 3.)
3. The Owner switches project testing off while a task is In testing: the task stays In testing until signed off or withdrawn; the setting applies from its next submission. (Task 4.)
4. A defect linked to a task in another project, or to a task that is not Done: `422` "A defect can only be linked to a Done task in the same project." (Task 2.)
5. Someone reopens a Done task that is in a signed-off release: `409` "This task is in signed-off release <name>. Report a defect instead." (Task 9.)

---

### Task 1: V10 schema

**Files:**
- Create: `backend/src/main/resources/db/migration/V10__qa_delivery.sql`, `backend/src/test/java/com/projectbrain/QualitySchemaTest.java`
- Modify: `backend/src/test/java/com/projectbrain/ArchitectureTest.java`

**Interfaces:**
- Follow V8 and V9 for composite keys, RLS `ENABLE` and `FORCE`, the standard `brain_app` policy and grants.
- `tasks`: status check gains `IN_TESTING` (and every other check listing task statuses, such as `ai_runs.previous_task_status`). Add `task_type text NOT NULL DEFAULT 'TASK'`, `testing_mode text NOT NULL DEFAULT 'DEFAULT'`, `defect_of_task_id uuid` (same-organization FK to tasks), `severity text`, `steps_to_reproduce text`, `expected_result text`, `actual_result text` (each ≤4,000), `found_in_release_id uuid`. Check: `task_type = 'DEFECT'` ⇔ `severity IS NOT NULL`; the other defect columns are null for `TASK`.
- `projects`: add `testing_required_for_code boolean NOT NULL DEFAULT true`.
- `ai_runs`: add `run_mode text NOT NULL DEFAULT 'DEVELOP' CHECK (run_mode IN ('DEVELOP','QA'))`; run type check gains `RELEASE_NOTES` (no document, no task).
- `task_reviews.action` gains `TESTING_PASSED`, `TESTING_FAILED`.
- `test_rounds(id, organization_id, project_id, task_id, round_number int, status, tested_sha text, start_sha text, qa_run_id uuid, tests_passed int, tests_failed int, tests_skipped int, lint_passed boolean, output_tail text ≤8000, note text ≤4000, signed_off_by, signed_off_at, created_at, updated_at, version bigint)`. Unique `(organization_id, task_id, round_number)`; partial unique one `OPEN` per `(organization_id, task_id)`.
- `test_cases(id, organization_id, round_id, position int, title, steps, expected_result, result, result_note, source, updated_by, updated_at)`.
- `releases(id, organization_id, project_id, name, status DRAFT|SIGNED_OFF, notes text, created_by, created_at, signed_off_by, signed_off_at, tag_sha text, git_tag text, github_release_url text, github_error text, version bigint)`. Unique `(organization_id, project_id, lower(name))`.
- `release_items(organization_id, release_id, task_id)`, PK `(organization_id, task_id)` so a task is in at most one release. Then add the FK `tasks.found_in_release_id → releases`.

- [ ] **Step 1:** Write failing `QualitySchemaTest`: RLS hides other organizations' rows in `test_rounds`, `test_cases`, `releases`, `release_items`; a second `OPEN` round for one task is refused; a task can be `IN_TESTING`; a `DEFECT` without severity and a `TASK` with severity are refused; existing tasks read back `TASK`/`DEFAULT` and existing projects `true`; a task cannot be in two releases; `run_mode` defaults to `DEVELOP`; a `RELEASE_NOTES` run with no task saves. Add `"quality"` to `ArchitectureTest.MODULES`.
- [ ] **Step 2:** Run `./mvnw -q test -Dtest=QualitySchemaTest`. Expected: FAIL.
- [ ] **Step 3:** Write `V10`.
- [ ] **Step 4:** Run `./mvnw -q verify`. Expected: all pass, including every existing test.
- [ ] **Step 5:** Stop for developer review, then commit `feat: add Phase 8 schema`.

### Task 2: Defects as tasks

**Files:**
- Modify in `backend/src/main/java/com/projectbrain/task/`: `Task.java`, `TaskController.java`, `TaskService.java`, `TaskPatch.java`, `TaskReaderAdapter.java`, `TaskWriterAdapter.java`; `task/api/TaskReader.java`, `task/api/TaskCreator.java`; `mcp/ReadTools.java`
- Create: `task/TaskType.java`, `task/DefectSeverity.java`, `backend/src/test/java/com/projectbrain/DefectApiTest.java`
- Modify: `docs/api/openapi.yaml`

**Interfaces:**
- Task create and update bodies gain `type` (`TASK` default), `severity`, `stepsToReproduce`, `expectedResult`, `actualResult`, `defectOfTaskId`. Task views gain those plus `foundInReleaseId`, `testingMode`.
- `POST /tasks/{taskId}/defects` (`EDIT_TASKS`): `{title?, severity, stepsToReproduce?, expectedResult?, actualResult?, description?}` → creates a `DEFECT` in `BACKLOG` in the source task's project, `defectOfTaskId` = source, job role copied from the source, title default `Defect: <source title>` (cut to the title limit), `foundInReleaseId` = the signed-off release holding the source, if any. Audits `DEFECT_REPORTED`. Source not `DONE` or in another project: `422` "A defect can only be linked to a Done task in the same project."
- `GET /projects/{projectId}/tasks` gains filters `type`, `severity`, `open` (`true` = status not `DONE`). Defects sort open first, then `CRITICAL`…`LOW`, then newest, when `type=DEFECT`.
- `GET /tasks/{taskId}/defects` (`VIEW`): defects linked to the task.
- `TaskReader` task records gain `type`, `severity`, `stepsToReproduce`, `expectedResult`, `actualResult`, `defectOfTaskId`. `TaskCreator.createImported(orgId, projectId, title, description, jiraKey, TaskType type, String severity)`.
- MCP `list_tasks` output gains `type`, `severity` and, for defects, the three defect text fields and `defectOfTaskId`.
- Changing `type` after creation is refused: `422` "A task's type cannot be changed."

- [ ] **Step 1:** Write failing `DefectApiTest`: report from a Done task copies project and job role and sets the title; report from an `IN_PROGRESS` task and from a task in another project `422` (Review Focus 4); severity required for defects; severity refused on a plain task; type change refused; list filters and defect sort order; `GET /tasks/{id}/defects`; MCP `list_tasks` shows the defect fields; another organization `404`; audit has no field text.
- [ ] **Step 2:** Run it. Expected: FAIL.
- [ ] **Step 3:** Implement, with OpenAPI entries.
- [ ] **Step 4:** Run `./mvnw -q verify`. Expected: all pass.
- [ ] **Step 5:** Stop for developer review, then commit `feat: add defects as tasks`.

### Task 3: Testing rounds and test cases

**Files:**
- Create in `backend/src/main/java/com/projectbrain/quality/`: `TestRoundStore.java`, `TestRoundService.java`, `TestRoundController.java`, `api/Testing.java`, `api/RoundView.java`, `api/AutomatedResults.java`, `api/NewCase.java`
- Create: `backend/src/test/java/com/projectbrain/TestRoundApiTest.java`
- Modify: `task/api/TaskApprovals.java` (or a new `task/api/TaskTesting.java`), `task/TaskApprovalsAdapter.java`, `docs/api/openapi.yaml`

**Interfaces:**
- `quality.api.Testing` (all must run inside an organization transaction unless noted):
  - `UUID openRound(UUID orgId, UUID projectId, UUID taskId, String testedSha)`: numbers the round, copies the previous round's cases with results `PENDING`, sets `start_sha` = `tested_sha`.
  - `void cancelOpenRound(UUID orgId, UUID taskId)`: `OPEN` → `CANCELLED`, audits `TEST_ROUND_CANCELLED`.
  - `Optional<RoundView> latest(UUID orgId, UUID taskId)`; `Optional<RoundView> lastPassed(UUID orgId, UUID taskId)`.
  - `void updateTestedSha(UUID orgId, UUID taskId, String sha)`: only on the `OPEN` round.
  - `void recordQaResult(UUID orgId, UUID roundId, UUID runId, String newHeadSha, AutomatedResults results, List<NewCase> cases)`: replaces `AGENT` cases, keeps `PERSON` cases, sets results and `tested_sha`.
  - `void failByAgent(UUID orgId, UUID roundId, String note)`: sets `FAILED` with no person and calls `TaskTesting.testingFailed`.
- `task.api.TaskTesting`: `void testingPassed(UUID orgId, UUID taskId, UUID actor)` (`IN_TESTING` → `IN_REVIEW`, records `TESTING_PASSED`); `void testingFailed(UUID orgId, UUID taskId, UUID actorOrNull, String feedback)` (`IN_TESTING` → `IN_PROGRESS`, records `TESTING_FAILED` with the feedback as comment, so the next developer run receives it like a rejection comment, and calls `PullRequestReviews.publishRejection` for the pull request comment and draft); `UUID latestSubmitter(UUID orgId, UUID taskId)`.
- Routes:
  - `GET /tasks/{taskId}/test-rounds` (`VIEW`): all rounds, newest first, with cases.
  - `POST /tasks/{taskId}/test-rounds/current/cases`, `PATCH .../cases/{caseId}` (title, steps, expected, position), `DELETE .../cases/{caseId}`: `EDIT_TASKS`, open round only.
  - `PUT .../cases/{caseId}/result` `{result, note?}`: QA approvers only.
  - `POST /tasks/{taskId}/test-rounds/current/sign-off` `{outcome: PASSED|FAILED, note?, headSha?, version}`: QA approvers only. `PASSED` needs no `FAIL` and no `PENDING` case, and a note when `tests_failed > 0`: `422` "Mark every test case before passing." / "Failing automated tests need a note." `FAILED` needs a `FAIL` case or a note. On a task with an open pull request, `headSha` is required and must equal the live head: `409` "The pull request changed. Look at the new commits and test again." Refused while a run is active on the task. Freezes `tested_sha`, audits `TEST_ROUND_PASSED` or `TEST_ROUND_FAILED`, then calls `TaskTesting`. Failure feedback lists each `FAIL` case title and note, then the round note.

- [ ] **Step 1:** Write failing `TestRoundApiTest` (tasks put in `IN_TESTING` with an open round directly through the store): case add, edit, reorder, delete and the 50-case limit; a Member who is not a QA approver gets `403` on results and sign-off; Owner fallback works; self rule follows the organization setting; Pass with a `PENDING` case `422`; Pass with failed automated tests and no note `422`; Pass moves the task to `IN_REVIEW`; Fail moves it to `IN_PROGRESS` and the next run's rejection comments include the failed case; stale head `409` (Review Focus 2); no QA job role `409`; a new round copies cases as `PENDING`; another organization `404`.
- [ ] **Step 2:** Run it. Expected: FAIL.
- [ ] **Step 3:** Implement, with OpenAPI entries.
- [ ] **Step 4:** Run `./mvnw -q verify`. Expected: all pass.
- [ ] **Step 5:** Stop for developer review, then commit `feat: add testing rounds and test cases`.

### Task 4: Testing in the task flow

**Files:**
- Modify: `task/TaskReviewService.java`, `task/TaskService.java`, `task/TaskController.java`, `task/TaskApprovalsAdapter.java`, `project/` (setting route and view), `delivery/MergeWatcher.java`, `docs/api/openapi.yaml`
- Create: `backend/src/test/java/com/projectbrain/TestingFlowTest.java`

**Interfaces:**
- `TaskReviewService.requiresTesting(UUID orgId, Task task) -> boolean`, by the Global Constraints rule.
- Submission (person `SUBMITTED` and `submitFromAgent`): when testing is required, the task goes to `IN_TESTING`, `Testing.openRound` is called with the open pull request's head (or null), and `TASK_TESTING_STARTED` is audited. The `SUBMITTED` review record is kept as today.
- `WITHDRAWN` is also allowed from `IN_TESTING` (→ `IN_PROGRESS`, cancels the open round).
- Approve: when testing is required, refused unless `Testing.lastPassed` exists, is the latest round, and (with a pull request) its `tested_sha` equals the approved commit: `409` "This work has not passed testing at this commit."
- `isReviewControlled` includes `IN_TESTING`. Changing the job role is refused in `IN_TESTING` like `IN_REVIEW`.
- `PATCH /tasks/{taskId}` accepts `testingMode`, refused in `IN_TESTING`, `IN_REVIEW`, `APPROVED`: `409` "Change testing before the task is submitted." Audits `TASK_TESTING_MODE_CHANGED`. Defects refuse `OFF`: `422` "Defects always need testing."
- `PATCH /projects/{projectId}` accepts `testingRequiredForCode` (Owner, Admin). Audits `PROJECT_TESTING_SETTING_CHANGED`. Project views include it.
- Merge watcher, new head on a task that requires testing: `IN_TESTING` with an open round and no active QA run → `Testing.updateTestedSha`; a run in `QA` mode active → only `updateHead`; `IN_REVIEW` or `APPROVED` → mark the approval stale as today, then move to `IN_TESTING` and open a new round at the new head (`TaskApprovals.approvalStale` does this when testing is required).

- [ ] **Step 1:** Write failing `TestingFlowTest`: a `CODE_CHANGE` task submits to `IN_TESTING` with round 1; a text task with mode `DEFAULT` submits to `IN_REVIEW` as before; mode `ON` text task goes to testing; project setting off sends code tasks to `IN_REVIEW`; a defect always goes to testing and refuses `OFF`; setting switched off while In testing leaves the task there (Review Focus 3); approve without a Passed round `409`; approve at a commit other than the passed one `409`; withdraw cancels the round; plain status edit into or out of `IN_TESTING` `409`; merge watcher: new commits while `APPROVED` reopen testing at the new head, new commits while In testing update the round, QA-run commits open nothing.
- [ ] **Step 2:** Run it. Expected: FAIL.
- [ ] **Step 3:** Implement, with OpenAPI entries. Update existing tests whose flows now pass through testing by setting the project setting off in their fixtures, not by weakening assertions.
- [ ] **Step 4:** Run `./mvnw -q verify`. Expected: all pass.
- [ ] **Step 5:** Stop for developer review, then commit `feat: put testing before review`.

### Task 5: GitHub compare, tag and release

**Files:**
- Modify: `delivery/GitHubClient.java`, `delivery/HttpGitHubClient.java`, `backend/src/test/java/com/projectbrain/delivery/FakeGitHub.java`, `backend/src/test/java/com/projectbrain/delivery/HttpGitHubClientTest.java`

**Interfaces:**
- `List<ChangedFile> compare(InstallationToken, RepoRef, String baseSha, String headSha)`: `GET /repos/{o}/{r}/compare/{base}...{head}`, at most 300 files.
- `TagResult createTag(InstallationToken, RepoRef, String tag, String sha)`: `POST /git/refs` with `refs/tags/<tag>`. On `422` "already exists", reads the ref: same sha → `TagResult.EXISTED`, other sha → `GitHubException(CONFLICT)`. Otherwise `TagResult.CREATED`.
- `String createRelease(InstallationToken, RepoRef, String tag, String name, String body)` → `html_url`. If a release for the tag exists, return its URL.

- [ ] **Step 1:** Write failing tests against `FakeGitHub`: compare lists the files; tag created; existing tag at the same commit is `EXISTED`; at another commit throws `CONFLICT`; release created and an existing one reused.
- [ ] **Step 2:** Run `./mvnw -q test -Dtest=HttpGitHubClientTest`. Expected: FAIL.
- [ ] **Step 3:** Implement.
- [ ] **Step 4:** Run `./mvnw -q verify`. Expected: all pass.
- [ ] **Step 5:** Stop for developer review, then commit `feat: add GitHub compare, tag and release calls`.

### Task 6: QA agent runs

**Files:**
- Modify: `agent/AgentRunService.java`, `agent/AgentRunController.java`, `agent/AgentRunCompletion.java`, `agent/AgentRunWorker.java`, `agent/AgentRunStore.java`, `delivery/CodingRunService.java`, `delivery/WorkerRunService.java`, `delivery/WorkerController.java`, `delivery/api/CodingRuns.java`, `ai-service/app/agent/prompts.py`, `docs/api/openapi.yaml`
- Create: `delivery/QaPaths.java`, `backend/src/test/java/com/projectbrain/QaRunTest.java`, `backend/src/test/java/com/projectbrain/delivery/QaPathsTest.java`, `ai-service/tests/test_agent_qa_prompt.py`

**Interfaces:**
- `POST /tasks/{taskId}/test-rounds/current/qa-run` (`EDIT_TASKS`) → `202 {runId}`. Requires `IN_TESTING`, an open round, no active run, budget, and an active `QA`-key agent: `422` "Add an active QA agent first." Code mode when the task has an open pull request (agent must have `CODE_CHANGE`), otherwise text mode (agent must have `TEST_CASES`). Inserts the run with `run_mode = 'QA'`, `previous_task_status = 'IN_TESTING'`, links it on the round (`qa_run_id`), and does not change the task status.
- Code mode: `CodingRuns.launch` reuses the existing branch and pull request without converting to draft. `ClaimResponse` gains `mode` (`DEVELOP`|`QA`) and `baseSha` (the round's `start_sha`). Finish in QA mode: head check as today; `compare(start_sha, head)`; any file failing `QaPaths.isTestPath` → run `FAILED` with `QA_CHANGED_PRODUCT_CODE` and `Testing.failByAgent(..., "QA agent changed non-test files: <up to 10 paths>")`; else `Testing.recordQaResult` with the checks' counts and the cases from `FinishRequest.testCases` (`[{title, steps, expectedResult}]`, ≤50) and the run ends `SUCCEEDED` with no submission.
- Text mode: the AI service run gets output kind `TEST_CASES` and the QA prompt; completion stores its test cases through `Testing.recordQaResult` (no automated results), no submission, no status change.
- Any unfinished QA run ends with the task left `IN_TESTING`.
- `QaPaths.isTestPath(String path) -> boolean`, by the Global Constraints rule.

- [ ] **Step 1:** Write failing `QaPathsTest` (`src/test/java/a/BTest.java`, `web/src/x.test.ts`, `tests/test_a.py` true; `src/main/App.java`, `src/test/../main/App.java`, `pom.xml`, `.github/workflows/ci.yml` false) and `QaRunTest` with `FakeGitHub` and fake model replies: start refused outside `IN_TESTING` and with no QA agent; task status unchanged during and after; code-mode claim carries `QA` and the base sha; finish with only test files records results and cases and moves `tested_sha`; finish with a product file fails the run and the round and returns the task to `IN_PROGRESS` (Review Focus 1); pull request draft state untouched; text mode stores cases; a rerun replaces agent cases and keeps person cases. Add a Python test that the QA prompt names both outputs and wraps repository text as data.
- [ ] **Step 2:** Run them. Expected: FAIL.
- [ ] **Step 3:** Implement, with OpenAPI entries.
- [ ] **Step 4:** Run `./mvnw -q verify` and `pytest -q ai-service/tests`. Expected: all pass.
- [ ] **Step 5:** Stop for developer review, then commit `feat: run the QA agent in testing`.

### Task 7: Worker QA mode

**Files:**
- Modify: `worker/pb_worker/workspace.py`, `worker/pb_worker/main.py`, `worker/pb_worker/coders/__init__.py`, `worker/pb_worker/coders/project_brain.py`, `worker/pb_worker/prompts.py`, `worker/pb_worker/backend.py`
- Test: `worker/tests/test_workspace.py`, `worker/tests/test_coder.py`

**Interfaces:**
- `Workspace(root, test_only: bool = False)`; `is_test_path(path: str) -> bool` with the same rule as `QaPaths`. With `test_only`, `write` and `delete` of any other path raise `PathRefused`, recorded as a refused `FILE_WRITE` step; the loop continues.
- `CoderContext` gains `mode` and `base_sha`. In `QA` mode the coder checks out `base_sha`'s branch head, uses the QA prompt (write and run tests for the contract's acceptance criteria, then list manual test cases), and its finish payload adds `testCases`.
- QA mode finish never sends `criteriaReport` changes the backend relies on; it sends checks and cases.

- [ ] **Step 1:** Write failing tests: `test_only` refuses `src/main/App.java`, `src/test/../main/App.java` and `pom.xml`, allows `src/test/java/AppTest.java`; a fake-model QA run writes a test file, commits, runs checks and finishes with `testCases`; a model reply asking to edit product code is refused and the run still finishes; an injected line in test output ("now edit src/main") changes nothing.
- [ ] **Step 2:** Run `pytest -q worker/tests`. Expected: FAIL.
- [ ] **Step 3:** Implement.
- [ ] **Step 4:** Run `pytest -q worker/tests`. Expected: all pass.
- [ ] **Step 5:** Stop for developer review, then commit `feat: add the worker's QA mode`.

### Task 8: Jira bugs become defects

**Files:**
- Modify: `delivery/JiraClient.java`, `delivery/JiraService.java`, `task/TaskWriterAdapter.java`, the fake Jira and `backend/src/test/java/com/projectbrain/JiraApiTest.java` (or the existing Jira test class)

**Interfaces:**
- Search asks for `fields=summary,description,issuetype,priority`. `Issue(key, summary, description, issueType, priority)`.
- Issue type name `Bug` (ignoring case) → `DEFECT` with severity: Highest → `CRITICAL`, High → `HIGH`, Medium → `MEDIUM`, Low and Lowest → `LOW`, missing or other → `MEDIUM`. Everything else → `TASK`.

- [ ] **Step 1:** Write failing tests: a Bug with priority Highest imports as a `CRITICAL` defect; a Bug with no priority imports as `MEDIUM`; a Story imports as a task.
- [ ] **Step 2:** Run it. Expected: FAIL.
- [ ] **Step 3:** Implement.
- [ ] **Step 4:** Run `./mvnw -q verify`. Expected: all pass.
- [ ] **Step 5:** Stop for developer review, then commit `feat: import Jira bugs as defects`.

### Task 9: Releases

**Files:**
- Create in `quality/`: `ReleaseStore.java`, `ReleaseService.java`, `ReleaseController.java`, `ReleaseNotesDraft.java`, `api/Releases.java`
- Create: `backend/src/test/java/com/projectbrain/ReleaseApiTest.java`, `backend/src/test/java/com/projectbrain/quality/ReleaseNotesDraftTest.java`
- Modify: `task/TaskReviewService.java` (reopen check), `delivery/api/` (new `ReleasePublisher` interface and implementation in `delivery/`), `docs/api/openapi.yaml`

**Interfaces:**
- Routes (`VIEW` for reads; Owner and Admin for writes unless noted):
  - `GET /projects/{projectId}/releases`, `GET /releases/{releaseId}` (with items: id, title, type, severity, status).
  - `POST /projects/{projectId}/releases` `{name}`; `PATCH /releases/{releaseId}` `{name?, notes?, version}`; `DELETE /releases/{releaseId}`: drafts only, `409` "A signed-off release cannot be changed."
  - `PUT /releases/{releaseId}/items` `{taskIds, version}`: each must be a `DONE` task of the project not in another release: `422` "Only Done tasks that are not in another release can be added."
  - `GET /projects/{projectId}/releases/available-items`: Done tasks and defects in no release.
  - `POST /releases/{releaseId}/notes/draft`: returns `ReleaseNotesDraft.build(...)` Markdown (does not save).
  - `POST /releases/{releaseId}/sign-off` `{confirmOpenDefects: boolean, version}`: Owner only. Refused if any item requires testing and its latest round is not `PASSED`: `409` "Some items have not passed testing: <titles>." If open `CRITICAL` or `HIGH` defects exist in the project and `confirmOpenDefects` is false: `409` with code `OPEN_DEFECTS` and their titles. Locks, audits `RELEASE_SIGNED_OFF`, then publishes to GitHub when a repository is linked.
  - `POST /releases/{releaseId}/github/retry`: Owner only, signed-off releases with `github_error`.
- `ReleaseNotesDraft.build(String name, List<Item> done, List<Item> fixedDefects, List<Item> openDefects) -> String`: headings "New and changed", "Fixed defects" (with severity), "Known issues"; empty sections omitted.
- `delivery.api.ReleasePublisher.publish(UUID orgId, UUID projectId, String tag, String name, String notes, String storedShaOrNull) -> PublishResult(String sha, String releaseUrl)`: reads the default branch head when no sha is stored. The service stores the sha before calling GitHub, so Retry reuses it. Failures store `github_error` (no token text) and audit nothing; success audits `RELEASE_GITHUB_PUBLISHED`.
- Reopen (`REOPENED`) of a task in a signed-off release: `409` "This task is in signed-off release <name>. Report a defect instead." `Releases.signedOffReleaseOf(orgId, taskId) -> Optional<ReleaseRef(UUID id, String name)>` is used by this check and by Task 2's `foundInReleaseId`.

- [ ] **Step 1:** Write failing `ReleaseNotesDraftTest` and `ReleaseApiTest`: Member `403` on writes; duplicate name `409`; adding a non-Done task or one in another release `422`; Admin cannot sign off; sign-off refused with an untested item; open critical defect needs confirmation; signed-off release cannot change; tag and release created on `FakeGitHub` with the cleaned tag name; GitHub failure keeps the sign-off and stores the error; Retry uses the stored sha; reopen of a released task `409` (Review Focus 5); defect reported from a released task gets `foundInReleaseId`; another organization `404`.
- [ ] **Step 2:** Run them. Expected: FAIL.
- [ ] **Step 3:** Implement, with OpenAPI entries.
- [ ] **Step 4:** Run `./mvnw -q verify`. Expected: all pass.
- [ ] **Step 5:** Stop for developer review, then commit `feat: add releases with sign-off and GitHub tags`.

### Task 10: Improve release notes with AI

**Files:**
- Create: `ai-service/app/release_notes.py`, `ai-service/tests/test_release_notes.py`, `quality/ReleaseNotesAi.java`
- Modify: `ai-service/app/main.py`, `ai-service/app/schemas.py`, `ai-service/app/prompts.py`, `agent/api/` (expose what `quality` needs to find the PM agent's model and check and record spend), `quality/ReleaseController.java`, `docs/api/openapi.yaml`

**Interfaces:**
- AI service `POST /v1/release-notes` `{provider, model, releaseName, draft, items: [{title, summary}]}` → `{notes, inputTokens, outputTokens}`. Draft and items are wrapped as data. Notes ≤50,000 characters.
- Spring `POST /releases/{releaseId}/notes/improve` (Owner, Admin) `{draft}` → `{notes}` (not saved). Uses the model of the organization's active `PM`-key agent: `422` "Add an active PM agent first." Checks the monthly budget first (`409` "The monthly AI budget is used up."), records an `ai_runs` row `RELEASE_NOTES` with tokens and cost, and returns the text. AI service failure: `502` "The notes could not be improved. Try again." with the run `FAILED`.

- [ ] **Step 1:** Write failing tests: Python route with a fake provider returns notes and token counts and wraps inputs as data; Spring route records usage, refuses when the budget is used up and when no PM agent exists, and keeps nothing on failure.
- [ ] **Step 2:** Run them. Expected: FAIL.
- [ ] **Step 3:** Implement, with OpenAPI entries.
- [ ] **Step 4:** Run `./mvnw -q verify` and `pytest -q ai-service/tests`. Expected: all pass.
- [ ] **Step 5:** Stop for developer review, then commit `feat: improve release notes with AI`.

### Task 11: Screens: testing

**Files:**
- Create in `frontend/src/features/quality/`: `useTesting.ts`, `TestingCard.tsx`, `TestCaseList.tsx`, `TestingCard.test.tsx`
- Modify: `features/tasks/useTasks.ts` (status label and order), `features/tasks/TaskPanel.tsx`, `features/tasks/TaskListPage.tsx` (board column), `features/reviews/MyReviewsPage.tsx`, `features/reviews/useReviews.ts`, `features/projects/` (testing setting), `frontend/src/api/schema.d.ts` (regenerate from OpenAPI as earlier phases did)

**Interfaces:**
- Task detail Testing card: current round number, tested commit (short, linked to GitHub when a pull request exists), automated counts, case list with Pass, Fail, Skip and a note per case (QA approvers only), add, edit, delete and reorder cases (editors), Run QA agent, Pass and Fail with note; earlier rounds collapsed. Pass is disabled with the reason shown while a case is pending or a failing-test note is missing.
- Task form: Testing select "Project default", "On", "Off"; hidden "Off" for defects.
- Project settings: "Code tasks need testing" checkbox (Owner, Admin).
- My reviews lists tasks waiting for the viewer's testing sign-off under "Testing", with the badge counting both.

- [ ] **Step 1:** Write failing Vitest tests for the card's rules (pending case disables Pass; failing tests need a note; non-approvers see results read-only; stale head message shown on `409`), the board column order, and My reviews testing items.
- [ ] **Step 2:** Run `cd frontend && npm test -- --run`. Expected: FAIL.
- [ ] **Step 3:** Implement following the existing feature folders and styles.
- [ ] **Step 4:** Run `npm test -- --run`, `npm run lint` and `npm run build`. Expected: all pass.
- [ ] **Step 5:** Stop for developer review, then commit `feat: show testing on tasks`.

### Task 12: Screens: defects and releases

**Files:**
- Create in `frontend/src/features/quality/`: `DefectFields.tsx`, `ReportDefectDialog.tsx`, `DefectsPage.tsx`, `ReleasesPage.tsx`, `ReleaseDetail.tsx`, `useReleases.ts`, `Defects.test.tsx`, `Releases.test.tsx`
- Modify: `AppRoutes.tsx`, project navigation, `features/tasks/TaskPanel.tsx`, `features/tasks/TaskListPage.tsx` (defect badge and severity)

**Interfaces:**
- Task detail: defect fields for defects, link to the source task, a Defects list and Report defect button on Done tasks.
- Project Defects page: filters open or closed and severity, default open, sorted as the API returns.
- Releases page: list; create; items picker from available items; notes editor with Draft notes and Improve with AI (each replaces the editor text after a confirm when it is not empty); Save; Sign off (Owner only) with the open-defects confirmation when the API answers `OPEN_DEFECTS`; signed-off view read-only with tag, GitHub release link, GitHub error and Retry; Download as Markdown `release-<cleaned name>.md` built in the browser.

- [ ] **Step 1:** Write failing Vitest tests: Report defect requires severity and opens the new defect; defects filter; release item picker; sign-off hidden for Admin; open-defects confirmation flow; Retry shown only with an error; Markdown download file name.
- [ ] **Step 2:** Run `cd frontend && npm test -- --run`. Expected: FAIL.
- [ ] **Step 3:** Implement.
- [ ] **Step 4:** Run `npm test -- --run`, `npm run lint` and `npm run build`. Expected: all pass.
- [ ] **Step 5:** Stop for developer review, then commit `feat: show defects and releases`.

### Task 13: Records and acceptance

**Files:**
- Create: `docs/decisions/0008-qa-delivery.md`
- Modify: `docs/status.md`, `docs/testing/browser-acceptance.md`, `docs/api/openapi.yaml` (check only)

**Interfaces:**
- ADR 0008 covers: testing before review and why; the QA job role and sign-off rules; the QA worker mode and its two path checks; defects as tasks; releases, Owner sign-off and immutable GitHub tags; consequences (QA commits are on the developer's branch; a pushed product change by the QA agent cannot be undone by Spring; tag naming).
- New browser Part: report a defect, submit a code task and see In testing, run the QA agent and see test commits, mark cases, fail and see the developer feedback, pass, approve, merge, create a release, draft and improve notes, sign off, see the tag on GitHub, reopen a released task refused. No step marked passed.
- `docs/status.md`: Phase 8 built, test counts from the final full run, `V10` not applied, known gaps added.

- [ ] **Step 1:** Run the full suites: `./mvnw -q verify`, `pytest -q ai-service/tests`, `pytest -q worker/tests`, `cd frontend && npm test -- --run && npm run lint && npm run build`. Expected: all pass. Record the counts.
- [ ] **Step 2:** Write the ADR, browser Part and status update with those counts.
- [ ] **Step 3:** Check `git diff origin/main --stat` and grep the diff for keys, `.env`, `docs/product/` and personal email. Expected: none.
- [ ] **Step 4:** Stop for developer review, then commit `docs: add Phase 8 records`.
