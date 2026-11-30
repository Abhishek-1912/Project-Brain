# Phase 8: QA and Delivery Design

Status: Approved by the developer on 2026-11-30
Date: 2026-11-30
Builds on: Phase 7 design (`2026-11-30-phase-7-github-coding-agents-design.md`), ADR 0001 to ADR 0007
Roadmap line: "QA and delivery: Testing, defects, approvals"

## 1. Intent

Today a coding agent opens a pull request, runs the project's own tests, a person with the task's job role approves at a commit, and the task is Done when the pull request is merged. There is no real quality step: nobody is asked to test the work, a bug found later has nowhere to live, and there is no way to say "this is what we delivered".

Phase 8 adds three things the developer agreed in the conversation:

1. **A testing step.** Work is tested, by the QA agent and a QA person, before it can be approved.
2. **Defects.** A bug found after a task is Done becomes a Defect: a task of its own, linked to the task it came from, fixed and tested again through the same flow.
3. **Releases.** A named group of Done tasks and fixed defects, with release notes, signed off by the Owner, and tagged on GitHub when a repository is linked.

The developer runs a services business. This gives clients a clear answer to "what did we get, and was it tested?", and prepares Phase 9, where clients see and accept releases in the client portal.

## 2. Goals

1. Code tasks go through testing before review by default. Other tasks go through testing when someone turns it on. The Owner can switch the default off per project.
2. The QA agent, in one run per testing round, writes and runs automated tests on the task's pull request branch and writes manual test cases.
3. A QA person works through the test cases (pass, fail, skip with notes) and signs testing off as Passed or Failed. A Failed round sends the task back to the developer agent with the failed cases as feedback.
4. Every testing round is kept on the task: tested commit, automated counts, case results, who signed off.
5. Anyone who can edit tasks can report a Defect from a Done task (or on its own), with severity, steps to reproduce, expected and actual result. Defects use the same agents, contracts, pull requests, approvals, testing and Jira import as tasks.
6. A project shows its defects, open ones first, by severity.
7. Owner and Admin create Releases from Done tasks and defects. Release notes are drafted automatically and edited by a person. Only the Owner signs off. Sign-off locks the release, can create a git tag and GitHub Release, and gives a Markdown download.
8. Phases 1 to 7 keep working. A project with testing switched off behaves exactly as in Phase 7.

## 3. Non-goals

- Deploying anywhere, rollbacks, environments. They need a hosted environment and the real data readiness work first.
- Client acceptance of releases. That is Phase 9.
- Browser end-to-end tests (Playwright and the like) written or run by the QA agent. The worker image has no browser.
- Test coverage percentages, flaky test tracking, reusable regression suites across releases.
- Sending defects to Jira, or syncing defect fields with Jira after import.
- A Defect record for problems found while a task is still in testing or review. Those go back to the same task, as a failed round or a rejection.

## 4. Anti-goals

These would make Phase 8 a failure even if it works:

- An agent signing off testing, approving, or merging.
- A task that requires testing reaching Approved or Done without a Passed round at the commit that was reviewed.
- The QA agent changing product code instead of only adding or changing tests.
- A release signed off that contains work which needed testing and never passed it.
- Testing adding so much friction that the developer switches it off everywhere. One QA run and one checklist per round, no more.
- Breaking the Phase 7 rule that one task owns one open pull request.

## 5. Constraints

- Same as Phase 7: 8 GB M1 laptop, one worker at a time, free model tiers (small and bounded runs), dummy data only, public GitHub repository with no keys, private files or personal email.
- Spring keeps all data, permission and approval decisions. The AI service stays stateless.
- Migrations up to `V9` are merged; `V9` is not yet applied to Supabase. Phase 8 adds `V10` and must not edit earlier migrations.
- Modules call each other only through their `api` packages.

## 6. Approaches

Three ways were considered. The developer chose **A**.

- **A. A testing step on the existing task (chosen).** A new task status `IN_TESTING`, new tables for testing rounds and test cases, Defect as a task type with a link to its source task, the QA agent reusing the Phase 7 worker on the same branch, and a small Release table. Least new machinery; defects get agents, pull requests, approvals and Jira for free. Costs: the task status rules and several screens change, and earlier tests need updating.
- **B. A separate QA task per code task.** Testing becomes an automatic "Test: …" task. Status rules stay the same, but two tasks share one pull request, which breaks Phase 7's one-open-pull-request-per-task and approval-at-a-commit rules, and the task list doubles.
- **C. A separate QA module** with its own test plans, test runs and defect records. Cleanest on paper, but defects would need their own runs, pull requests, approvals and Jira link: roughly double the build.

## 7. Design

### 7.1 Where testing sits in the task flow

New task status **`IN_TESTING`**, shown as "In testing", with its own board column between In progress and In review.

```text
Backlog/To do -> In progress -> In testing -> In review -> Approved (code) -> Done
                     ^              |             |
                     +-- Failed ----+             |
                     +---------- Rejected --------+
```

- **Testing comes before review.** *(Claude's call, a change from the order said in the conversation.)* The QA agent adds commits to the branch. If testing came after review, those commits would make the reviewed commit stale and force a second review. With testing first, the job-role reviewer approves the final commit, including the tests, exactly as in Phase 7.
- When a submission arrives (agent run finishes, or a person submits) on a task that **requires testing**, the task moves to `IN_TESTING` and a new testing round opens, instead of going to `IN_REVIEW`. The submission and its review record are kept as in Phase 6 and 7, and stay waiting for review.
- A **Passed** round moves the task to `IN_REVIEW`. Review, approval at a commit, Approved, merge and Done work as in Phase 7.
- A **Failed** round moves the task to `IN_PROGRESS`, like a rejection: the failed cases and notes become feedback for the next developer run, Spring posts them as a pull request comment and sets the pull request back to draft (code tasks).
- **New commits after a Passed round** (seen by the merge watcher, or a new submission) open a new round and move the task back to `IN_TESTING`. New commits after approval do the same when testing is required (Phase 7 sent the task to `IN_REVIEW`). *(Claude's call.)* Commits pushed by the QA agent during its own run do not open a new round.
- Text tasks (no pull request): a Passed round moves to `IN_REVIEW`, approval moves straight to `DONE` as in Phase 6, and a Failed round moves to `IN_PROGRESS`; the next submission opens a new round. There is no commit check.
- **The tested commit** of a round can change until sign-off (the QA agent's commits move it) and is frozen at sign-off. Job-role approval of a code task is refused unless the approved commit equals the commit of the task's last Passed round. *(Claude's call.)*

**Which tasks require testing**

- Projects gain **`testing_required_for_code`**, default on. Owner and Admin can change it. Audited.
- Tasks gain **`testing_mode`**: `DEFAULT`, `ON` or `OFF`. `DEFAULT` means "on when the contract's output kind is `CODE_CHANGE` and the project setting is on, otherwise off". Anyone who can edit the task can change it while the task is not in testing or review. Audited.
- **Defects always require testing.** *(Claude's call.)*
- **Existing data:** `V10` sets every existing task to type `TASK` and testing mode `DEFAULT`, and every existing project to testing required. Tasks already in `IN_REVIEW` or `APPROVED` are not moved; the rule applies from their next submission. `V10` is written to apply on top of `V9` in one go, since `V9` is not yet applied to Supabase.

### 7.2 Testing rounds and test cases

- **`test_rounds`** (organization-scoped, RLS): organization, project, task, round number, tested commit (code tasks), status `OPEN`, `PASSED` or `FAILED`, the QA run (optional), automated results (tests passed, failed and skipped counts, lint result, output tail), sign-off note, signed off by, signed off at, created at. One open round per task (partial unique index).
- **`test_cases`** (organization-scoped, RLS): organization, round, position, title, steps, expected result, result `PENDING`, `PASS`, `FAIL` or `SKIP`, result note, source `AGENT` or `PERSON`, updated by, updated at.
- A new round copies the previous round's cases with results reset to `PENDING`. *(Claude's call: retesting the same cases is the normal case.)*
- People who can edit the task can add, edit, reorder and delete cases in an open round. Recording results is for people who can sign off (7.4).
- At most 50 cases per round, titles up to 200 characters, steps and notes up to 4,000. *(Claude's call.)*

### 7.3 The QA agent in testing

A **Run QA agent** button on an open round. Same Phase 6 checks (permission to run agents, budget, no active run on the task), using the project's QA agent. One QA run per round; running again replaces the agent's cases but never a person's. *(Claude's call.)*

**The run record:** a QA run is a normal `ai_runs` row of type `AGENT` on the task, with a new `run_mode` column (`DEVELOP` default, or `QA`) and a link from the round. It follows the Phase 6 and 7 lifecycle (tickets, run token, steps, model relay, watchdog, Stop). It does not depend on who submitted the work. It does not change the task's status or the pull request's draft state. *(Claude's call.)*

**Code tasks (pull request):** used when the task has an open pull request. A coding run in the Phase 7 worker, in a new **QA mode**:

- The worker checks out the task's branch at the round's tested commit.
- It may **only write test files**: paths under `src/test/`, `test/`, `tests/`, `__tests__/`, or file names ending in `.test.*`, `.spec.*`, `Test.java`, `Tests.java`, `IT.java`. Any other write is refused by the worker's file tool and recorded as a refused step. *(Claude's call: enforces the "QA never changes product code" anti-goal by construction, not by prompt.)* Spring also compares the branch from the round's starting commit to the new head through GitHub at finish. If any changed file is outside those patterns, the run fails, and Spring fails the round with the note "QA agent changed non-test files", which sends the task back to `IN_PROGRESS` so a developer can remove or keep those changes. A pushed commit cannot be undone by Spring, so this is the safe default. *(Claude's call.)*
- It writes and runs tests, commits and pushes in small steps to the same branch, as in Phase 7, then runs the full test and lint commands.
- It finishes with the automated results and a list of manual test cases (title, steps, expected result).
- Spring stores the results and cases on the round, sets the round's tested commit to the new head, and leaves the task in `IN_TESTING`. The QA agent never signs off.
- If its own new tests fail, that is reported as failing tests, not hidden. The QA person decides.

**Other tasks, or code tasks with no open pull request:** a Phase 6 text run of output kind `TEST_CASES` in the AI service. The cases go into the round. No automated results.

The standard QA agent gets a new version whose prompt covers both modes. Its `CODE_CHANGE` kind from Phase 7 is reused for QA mode; the run itself carries the mode. *(Claude's call.)*

### 7.4 Signing testing off

- Who may record results and sign off: a person with the **QA job role** on the project, with the Owner fallback and the organization's self-approval setting, as in Phase 1.5. "Self" here means the person who submitted the work or started the developer agent run being tested; starting the QA agent does not count. When no one else can sign off, the same rules and messages as Phase 1.5 approval apply. *(Claude's call.)*
- **Pass** is allowed when no case is `FAIL` and none is `PENDING`. If the automated results include failures, a note is required. *(Claude's call.)*
- **Fail** needs at least one `FAIL` case or a note.
- On code tasks, sign-off sends the head commit the person tested; Spring refuses if the pull request has moved on, as approval does in Phase 7.
- Sign-off is audited. The My reviews page and its badge include tasks waiting for the person's testing sign-off.
- Testing sign-off is not the job-role approval. The job-role reviewer still approves afterwards.

### 7.5 Defects

- Tasks gain **`task_type`**: `TASK` (default, all existing rows) or `DEFECT`.
- Defect fields on tasks: **`defect_of_task_id`** (optional, same project), **`severity`** (`CRITICAL`, `HIGH`, `MEDIUM`, `LOW`, required for defects), **`steps_to_reproduce`**, **`expected_result`**, **`actual_result`**, **`found_in_release_id`** (optional). These are null for normal tasks. Database checks keep them consistent.
- **Report defect** button on a Done task (pre-fills the link, title and job role from the source task), and a **New defect** option where tasks are created. Anyone who can create tasks can report one. Audited.
- A defect starts in `BACKLOG`. It then works like any task: contract (drafted with the defect fields as input), agent runs, pull request, testing (always), review, merge, Done. The developer agent and QA agent see the defect fields as task data through MCP.
- The source task page lists its defects. A project **Defects** view lists defects with filters for open or closed and severity, open critical first.
- **Jira import:** tickets of issue type Bug import as defects, with severity mapped from Jira priority (Highest to Critical, High to High, Medium to Medium, Low and Lowest to Low, none to Medium). *(Claude's call.)*
- MCP `get_task` and `list_tasks` include type and defect fields. MCP can still create plain tasks only. *(Claude's call.)*

### 7.6 Releases

- **`releases`** (organization-scoped, RLS): organization, project, name (unique per project), status `DRAFT` or `SIGNED_OFF`, notes (Markdown, up to 50,000 characters), created by, created at, signed off by, signed off at, git tag, GitHub release URL, GitHub error (for retry).
- **`release_items`**: release, task. A task belongs to at most one release (unique). Only `DONE` tasks and defects can be added.
- Owner and Admin create, edit and delete draft releases and choose their items. Signed-off releases cannot be changed or deleted.
- **Release notes draft:** a **Draft notes** button builds notes from the items without AI: new work, fixed defects (with severity), and the project's defects that are open when the draft is built, as known issues. A defect fixed after an earlier release simply goes into a later release; `found_in_release_id` keeps the link to where it was found. An **Improve with AI** button sends that draft and the items' titles and summaries to a one-off AI service call that rewrites it as client-friendly notes, under the organization's budget and recorded in usage. A person edits the result. *(Claude's call: the release is not a task, so this is a single model call, not an agent run, and it still works with no model available.)*
- **Sign-off:** Owner only. Refused if any item required testing and its last round is not `PASSED`. If the project has open `CRITICAL` or `HIGH` defects, the Owner sees them and must tick a confirmation. Sign-off locks the release and is audited.
- **GitHub:** if the project has a linked repository, sign-off creates a lightweight tag named after the release (cleaned to a valid tag name) at the default branch's head, and a GitHub Release with the notes. The GitHub App needs no new permission (contents write). The default branch's head is read once at sign-off and stored on the release, so Retry uses the same commit. A tag that already exists at that commit counts as done; one at another commit is an error. A GitHub failure does not undo the sign-off: the error is shown on the release with a Retry button, as Jira failures are in Phase 7. Tags are never moved or deleted by Project Brain. *(Claude's call.)*
- **Improve with AI** is a new AI service route. Spring checks the organization's monthly budget, uses the model of the project's PM agent, and records the tokens as an `ai_runs` row of a new type `RELEASE_NOTES`. *(Claude's call.)*
- **Download as Markdown** for any release, built in the browser like the Phase 3 download.
- A defect reported from a task that is in a signed-off release gets `found_in_release_id` set automatically.

### 7.7 Screens

- **Board:** In testing column.
- **Task detail:** Testing card with the current round (tested commit, automated results, case checklist with pass, fail, skip and notes, Run QA agent, Pass, Fail) and earlier rounds collapsed. Testing mode control. Defect fields for defects. Defects list and Report defect on Done tasks.
- **Project:** Defects view, Releases page (list, create, items picker, notes editor with Draft notes and Improve with AI, Sign off, Retry GitHub, Download), and the testing-required setting.
- **My reviews:** testing sign-offs alongside approvals.
- **Agent activity:** QA runs labelled as such.

### 7.8 Records

- `V10` migration for all new tables and columns, the new status, RLS on every new table.
- ADR 0008: testing step, defects as tasks, releases and the QA worker mode.
- OpenAPI updated for every new route. `docs/status.md` and known gaps updated at the end.
- Phase 8 steps added to `docs/testing/browser-acceptance.md`, none marked passed.

## 8. Testing

- **Spring:** status moves for tasks with testing on and off; round opening on submission and on new commits (and not on QA commits); case limits; sign-off permissions (QA role, Owner fallback, self rule), Pass and Fail rules, stale commit refusal; Failed feedback reaching the next run and the pull request comment; QA run finish refusing non-test file changes; defects (fields, checks, Report defect, Jira Bug import and severity mapping); releases (items rules, sign-off refused with untested items, warning on open critical defects, locking, tag and release with a fake GitHub, Retry); MCP fields; RLS on every new table.
- **Worker:** QA mode refuses writes outside test paths, including tricky paths (`src/test/../main/X.java`), and still commits and runs checks.
- **AI service:** the release notes rewrite route with a fake model.
- **Frontend:** In testing column, Testing card and checklist, Pass and Fail rules, testing mode control, defect form and list, releases page, My reviews with testing items.
- **Browser:** a new Part in `docs/testing/browser-acceptance.md`, not marked passed until the developer runs it.

## 9. Left to the builder

- Exact test file patterns per stack, within 7.3.
- Release notes layout and the AI prompt.
- Screen layout, following the existing app style.
- Exact limits and polling intervals, within the spirit of section 7.
