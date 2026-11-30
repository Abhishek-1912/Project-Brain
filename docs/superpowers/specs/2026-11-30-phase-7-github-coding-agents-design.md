# Phase 7: GitHub and Coding Agents Design

Status: Draft, waiting for the developer's approval
Date: 2026-11-30
Builds on: Phase 6 design (`2026-11-26-phase-6-agent-orchestration-design.md`), ADR 0001 to ADR 0006
Roadmap line: "Branches, isolated workers, PRs". Jira is added here by the developer's choice.

## 1. Intent

In Phase 6 agents write text. A code submission is a list of draft files that a person can download as a ZIP. Phase 7 makes agents deliver real code the way a human developer does: on a branch in the client's GitHub repository, as a pull request, with tests run, reviewed by a person with the matching job role.

The developer runs a services business. Each client project gets its own private repository, owned by the client or by the developer (and handed over later). The developer wants to **watch a run live**: the branch and a draft pull request appear as soon as the run starts, commits land in small steps, and Agent activity shows each step ("wrote src/x.ts", "ran tests: 3 failed") with links to the changes.

Some clients track work in Jira, so a Project Brain project can also be linked to a Jira project: tickets come in as tasks, and Jira hears about the pull request and when the work is done.

## 2. Goals

1. Link one GitHub repository to a project through a Project Brain GitHub App installed only on that repository.
2. A person runs a coding agent on a task. Project Brain creates the branch and a draft pull request at once, and the agent works in an isolated container, committing and pushing in small steps.
3. Each step is shown live on the task and on Agent activity, with links to commits.
4. The agent runs the project's tests and lint inside the container. Results are part of the submission.
5. When the agent finishes, the pull request becomes ready for review. A person with the task's job role approves or rejects in Project Brain. A rejection comment goes back to the agent, which updates the same pull request on the next run.
6. A person merges on GitHub. The task becomes Done only when the pull request is merged.
7. Workers run behind one `WorkerRunner` interface. Phase 7 builds local Docker and GitHub Actions runners.
8. Our own LangGraph agent does the coding, behind a slot that a later phase can fill with Claude Code.
9. Jira: link a Jira project, import tickets as tasks, add the pull request link to the ticket, and mark the ticket done when the task is Done.
10. Phase 6 keeps working: budgets, run tokens, text submissions, Download as ZIP, and projects with no linked repository.

## 3. Non-goals

- Project Brain merging pull requests. A person merges on GitHub.
- Creating repositories from Project Brain. The developer or client creates them on GitHub. *(A Create repo button may come later.)*
- Claude Code, Codex or other outside coding tools in the worker. Phase 7 leaves room for them only.
- Stacks other than Java/Spring and React/TypeScript in the worker image.
- Production deploys of any kind. Deploying needs Owner approval and comes later.
- Cloud worker servers and managed sandboxes. They come later behind the same interface.
- Syncing every Jira comment, field or edit both ways.
- Paid models. Phase 7 is built and tested on free tiers. Paid models can be added to the model list later with no design change.
- Several repositories per project.

## 4. Anti-goals

These would make Phase 7 a failure even if it works:

- An agent approving, merging, or pushing to the default branch.
- A worker holding the developer's own GitHub key, model keys, or any key wider than one repository for one run.
- Code reaching Done without a person approving the exact commit that was merged.
- A run that can spend past its cap or the monthly budget.
- A worker that slows the developer's 8 GB laptop to a crawl, or keeps running after its time limit.
- Text in the repository or a Jira ticket being able to make the agent do anything outside its run.

## 5. Constraints

- The developer's laptop is an 8 GB M1. Docker plus one worker must stay around 3 GB in total. One coding run at a time locally.
- Free model tiers only: Groq allows about 8,000 tokens a minute, Gemini Flash is more generous. Runs must be small and bounded. Realistic tasks are like "add one endpoint with a test".
- GitHub's free plan gives about 2,000 Actions minutes a month for private repositories.
- The backend runs on localhost during development, so GitHub cannot call it (no webhooks) and GitHub Actions cannot reach it without a tunnel.
- The GitHub repository of Project Brain itself is public. No keys, private files or personal email may be committed.
- Dummy data only, as in every earlier phase.
- Spring keeps all data, permission and approval decisions (ADR 0003, ADR 0006). The AI service stays stateless with no database access.

## 6. Approaches

Three ways to build the core were considered. The developer chose **A**.

- **A. Self-contained worker (chosen).** Each run starts one container with the repository, Java, Node and our agent. The agent edits, tests, commits and pushes from inside it, and reports each step to Spring. Model calls go through Spring, so the container never holds model keys. The same image runs on local Docker, GitHub Actions, or a cloud server later, and Claude Code can later run in the same container in place of our agent. Costs: the most new parts (worker image, step reporting, model relay), and Docker uses 2 to 3 GB of memory while a run is going.
- **B. The brain stays in the AI service, the container is its hands.** LangGraph keeps running in the Python AI service and calls into the container to read, write and run commands. Reuses more Phase 6 code, but the AI service must reach into each container, which is awkward on GitHub Actions and the cloud, and Claude Code (which runs its own loop) would not fit.
- **C. No container.** The AI service commits through the GitHub API and GitHub Actions runs tests on each push. Lightest locally, but each test result waits minutes, uses up free Actions minutes fast, and there is no isolated worker.

## 7. Design

### 7.1 GitHub App and repository links

- The developer creates one **GitHub App** for their Project Brain installation (a setup guide goes in `docs/`). Permissions: contents read and write, pull requests read and write, commit statuses read and write, metadata read. No webhooks. Its app id and private key are backend settings read from the environment, never committed.
- Whoever owns the repository (the developer or the client) installs the app and picks only that repository.
- **`project_repositories`** (organization-scoped, RLS): organization, project, GitHub owner, repository name, repository id, installation id, default branch, linked by, linked at. One repository per project. *(Claude's call.)*
- Owner and Admin link and unlink a repository on the project screen. Linking checks through the app that it can see that repository, and reads its default branch. Linking and unlinking are audited. Unlinking is refused while a coding run is active.
- **Short-lived keys:** Spring signs a short JWT with the app key and asks GitHub for an installation token restricted to the one repository id and only the permissions the step needs. GitHub tokens last at most one hour. Spring uses them for its own calls and gives one, for contents only, to the worker for one run.
- If the repository moves from the developer to the client, the link keeps working once the app is installed on the new owner's side and the owner and name are updated (a Re-check button on the project screen does this).

### 7.2 Which work goes to Git

- New output kind **`CODE_CHANGE`**: the work is a pull request, not text.
- Today each agent version has exactly one output kind. `V9` changes this to a **set of output kinds** per agent version, and a run needs the contract's kind to be in the chosen agent's set. Existing versions are backfilled with their one kind. The standard Backend, Frontend, QA and DevOps agents get a new version with `CODE_CHANGE` added to their set. PM and Architect keep their document kinds. The agent edit form shows output kinds as checkboxes. *(Claude's call.)*
- A task's contract may choose `CODE_CHANGE` only when the project has a linked repository. Contracts made from stories default to `CODE_CHANGE` for those four job roles when a repository is linked, and to the Phase 6 default otherwise.
- Every other output kind runs exactly as in Phase 6, in the AI service, with text submissions and Download as ZIP.

### 7.3 Starting a coding run

The Phase 6 Run checks all apply (permission, contract, no active run, budget). Coding runs add: the project has a linked repository, the app can still reach it, and a worker runner is configured and has a free slot.

1. Spring creates the run (`ai_runs`, run type `AGENT`, status `QUEUED`), moves the task to `IN_PROGRESS`, and audits it, as in Phase 6.
2. **First run on the task:** Spring creates the branch `pb/<task short id>-<title slug>` from the default branch and adds one empty commit ("Start: <task title>") through the GitHub API, because GitHub needs at least one commit before a pull request can open. It then opens a **draft pull request** whose description links back to the task and lists the contract's goal and acceptance criteria. The branch name and pull request number are stored in **`task_pull_requests`** (organization, project, task, repository, branch, number, URL, state, head commit, approved commit, created at). A task has at most one **open** pull request (a partial unique index). Closed and merged ones stay as history. If a task needs a fresh pull request, its branch gets a suffix (`-2`, `-3`). *(Claude's call.)*
3. **Later runs on the task** (after a rejection) reuse the same branch and pull request. Spring sets the pull request back to draft.
4. Spring creates a run token (Phase 6) and a one-time **worker ticket**, then asks the `WorkerRunner` to start the worker with only the run id, the backend address and the ticket.
5. The task page and Agent activity show the draft pull request link straight away.

### 7.4 The worker ticket and what the worker holds

- The ticket is random, stored hashed, used once, and expires 2 minutes after it is made. The worker exchanges it at `POST /api/worker/claim` for: the run token, a GitHub token limited to that repository with contents write only, the branch name, the contract, the agent's role prompt and playbook, the earlier rejection comments, and the run's caps. *(Claude's call: nothing secret is placed in container settings or GitHub Actions inputs, where logs and screens can show it.)*
- The worker never receives model keys, the developer's keys, the GitHub App key, or the service token.
- The run token gains three worker-only routes, all checked against the run: report a step, ask for a model call, and finish. The token stops working when the run ends, as in Phase 6.

### 7.5 WorkerRunner

```text
WorkerRunner
  start(run id, ticket, backend address, limits) -> worker handle
  stop(worker handle)
  isAlive(worker handle)
```

- **Limits** passed on every start: time (default 20 minutes), CPU (2), memory (2 GB), disk (5 GB), network rules.
- **LocalDockerRunner:** starts the worker image with those limits, as a non-root user, with no host folders mounted, no Docker socket, and a read-only file system except the working folder. Containers carry a label with the run id. Network: only GitHub, the backend, Maven Central and the npm registry, through a small allowlist proxy on an internal Docker network. *(Claude's call. The exact proxy is left to the builder, within the memory limit.)* One run at a time by default.
- **GitHubActionsRunner:** starts a `workflow_dispatch` run of a worker workflow in a private "workers" repository owned by the developer, passing only the run id and ticket. The GitHub App is also installed on the workers repository, with actions write there, so Spring can start the workflow with a short-lived token. The worker image is published as a private package in the developer's GitHub container registry, and the workflow pulls it with its own built-in token. The workflow runs the same worker image. It needs a backend address that GitHub can reach, so on the laptop it works only through a tunnel. Phase 7 builds it and tests it with a fake GitHub, and checks it once for real through a tunnel. *(Claude's call.)*
- Which runner is used is a backend setting. The default is local Docker.
- **Heartbeats:** the worker reports at least every 60 seconds. A run with no heartbeat for 2 minutes, or past its time limit, is stopped through the runner and marked `FAILED`. Startup recovery stops containers labelled with any active run id, then fails those runs as in Phase 6.

### 7.6 The worker image and the coding agent

- One image `project-brain-worker`: Java 17, Maven, Gradle, Node 20, git, ripgrep, Python and the agent. Kept as small as practical. Its definition and code live in a new top-level `worker/` folder.
- **The coding slot:** the worker's entry point loads a coder by name. Phase 7 has one coder, `project-brain`, our LangGraph agent. A later Claude Code coder plugs in here and uses the same step, model and finish routes. *(Claude's call.)*
- **The agent's loop:**

```text
claim -> clone branch -> load inputs (MCP) -> plan -> work loop -> run checks -> self-check -> finish
                                                   |                              |
                                                   +-- cap reached ---------------+--> finish LIMIT_REACHED
                                                   +-- conflict found --------------> finish NEEDS_INPUT
```

- **Tools in the work loop:** list files, read a file, search the code, write a file, delete a file, run a command, and the agent version's MCP read tools. Commands are limited to an allowlist per stack (build, test and lint commands for Maven, Gradle and npm), each with its own time limit (default 5 minutes). File paths must stay inside the repository. `.git` and `.github/workflows/` cannot be written: GitHub refuses workflow changes without an extra permission, and a changed workflow could reach the repository's secrets. A task needing workflow changes is done by a person. *(Claude's call.)*
- **Small commits:** after each step that changed files, the worker commits with a short message and pushes to the run branch. Only the run branch is ever pushed.
- **Run checks:** before finishing, the worker runs the project's test and lint commands, found from the repository (Maven, Gradle or npm scripts). Their pass and fail counts and the tail of the output go in the submission.
- **Self-check:** each acceptance criterion marked met or not met, with a reason, as in Phase 6.
- Repository files, test output and MCP results are wrapped as project data, never instructions, in every prompt.

### 7.7 Model calls go through Spring

- The worker asks Spring for each model call (`POST /api/worker/runs/{id}/model`). Spring checks the run is active and the token cap would not be passed, then relays the call to a new AI service route that makes one model call with the given provider, model and tool definitions, and returns the reply with token counts.
- Spring records the tokens and cost on the run before answering. So Spring, not the worker, enforces the token cap and the budget, and spending is recorded even if the worker dies. *(Claude's call.)*
- Provider keys stay in the AI service. The worker never talks to the AI service directly.

### 7.8 Steps and live watching

- **`agent_run_steps`** gains kinds `FILE_WRITE`, `FILE_DELETE`, `COMMAND`, `COMMIT` and `CHECK`, alongside `MODEL` and `TOOL`. Each step has a short summary written by the worker from facts, not by the model ("wrote src/main/java/.../UserController.java", "ran tests: 12 passed, 3 failed", "committed a1b2c3d"), and an optional link (the commit on GitHub).
- Spring saves each step as it arrives, as in Phase 6. The task page shows the steps with links, refreshed by polling. Agent activity shows each run's latest step summary and the pull request link.
- **Change from Phase 6:** Agent activity showed no project text beyond names. It now shows the latest step summary, which can contain a file path, because the developer asked for it. It is shown only to people who can view that project. *(Change agreed in the conversation, scope is Claude's call.)*
- Command output is not stored in steps. Only counts and the final checks' output tail are kept, in the submission.

### 7.9 Finishing a run

1. The worker calls `finish` with: the outcome, the final commit, the checks' results, the criteria report and a short summary.
2. Spring confirms through GitHub that the branch's head is that commit. If not, the run fails.
3. For a finished run: Spring marks the pull request ready for review, saves an `agent_submissions` row of kind `CODE_CHANGE` (pull request link, head commit, changed files list from GitHub, checks' results, criteria report, summary), and moves the task to `IN_REVIEW` with a `SUBMITTED` review record, all as in Phase 6. Failed checks are shown at the top for the reviewer and do not hide the submission.
4. For `NEEDS_INPUT`, `LIMIT_REACHED` or `FAILED`: the task goes back to its earlier status, the reason is shown, and the commits already pushed stay on the branch. The pull request stays a draft.
5. Spring revokes the run token and stops the worker.

### 7.10 Stop button

Coding runs are longer, so a person who can edit the task may press **Stop** on an active coding run. Spring stops the worker, keeps the commits and recorded usage, and marks the run `FAILED` with reason `STOPPED`. Audited. *(Claude's call. Phase 6 text runs still have no Stop.)*

### 7.11 Review, approval and merge

- The reviewer sees the submission: checks' results, criteria report, changed files, and a link to the pull request on GitHub. Reviewing the code itself happens on GitHub or in VS Code or Cursor.
- **Approve** sends the head commit the reviewer saw. Spring refuses if the pull request has moved on since, with a plain message to look again. Approval follows Phase 6 rules (job role, Owner fallback, self-approval setting) and stores the approved commit.
- After approval the task moves to a new status, **`APPROVED`**, shown as "Approved, waiting for merge". `V9` adds it to the task status check. The board gets an Approved column.
- Spring sets a commit status `project-brain/approval` = success on the approved commit. The setup guide recommends branch protection on the default branch requiring that status, so GitHub itself blocks a merge without approval. *(Claude's call.)*
- **Reject** needs a comment, as in Phase 6. Spring posts the comment on the pull request so it is visible on GitHub, sets the pull request back to draft, and moves the task to `IN_PROGRESS`. The next run gets all earlier rejection comments and starts from the branch's current head, including any commits a person pushed.
- An agent never approves or merges. `task_reviews.actor_id` is always a person.

### 7.12 Watching GitHub for the merge

A scheduled job in Spring (every 2 minutes, *Claude's call*) checks every open pull request in `task_pull_requests` whose task is not `DONE`:

- **Merged:** if a coding run is active, it is stopped first. The task moves to `DONE` from whatever status it is in and the pull request is recorded as merged. If it was merged without approval, or at a commit other than the approved one, the task still becomes `DONE` (the code is in), but the audit record and task history say "merged without approval in Project Brain". *(Claude's call: branch protection prevents this when set up.)*
- **Closed without merge:** the task moves to `IN_PROGRESS` with the note "PR closed without merge". A new run then opens a fresh branch and pull request.
- **New commits after approval:** the approval no longer counts, the commit status is removed, and the task moves back to `IN_REVIEW`.
- **New commits while in review:** the head shown to the reviewer is updated.
- Status changes made by this job are audited with source `GITHUB` and no actor.

The job only reads GitHub and is limited to the repositories linked in each organization. It assumes one backend instance, like the other background jobs.

### 7.13 Jira

- **`jira_connections`** (one per organization, Owner only): Jira Cloud site address, account email, API token, connected by, connected at. The token is encrypted in the database with a key from the backend's environment, never returned to the browser, and never given to a worker. The setup guide recommends a dedicated Jira account for Project Brain rather than a person's own account. *(Claude's call: Jira OAuth needs a public callback address, which the laptop does not have.)*
- **`project_jira_links`:** project, Jira project key. Owner and Admin link one Jira project per Project Brain project.
- **Import:** an **Import from Jira** button on the project's task list fetches open tickets (status not in a done category) and creates a task for each new one, with the ticket's summary as title, its description, and the ticket key stored on the task (`tasks.jira_issue_key`, unique per project). Tickets already imported are skipped. Imported tasks have no job role and no contract until someone sets them, and cannot be run until then. *(Claude's call.)* Each import is audited with its count.
- **Outbound:** when a coding run opens the pull request, Spring adds a link to it on the ticket. When the task becomes `DONE`, Spring moves the ticket to a transition whose target is in the done category. If none is available, it adds a comment instead and shows a warning on the task.
- Jira failures never block Project Brain. They are recorded on the task with a Retry button.
- Jira ticket text is project data. It is wrapped as data in prompts, like everything else.

### 7.14 Credentials summary

| Who | Holds | Never holds |
| --- | --- | --- |
| Spring | GitHub App key, Jira token (encrypted), service token, encryption key, all from the environment | Model keys |
| AI service | Model provider keys, service token | GitHub, Jira, database |
| Worker | One-time ticket, then a run token and a one-repository contents token for one run | Model keys, the developer's keys, the GitHub App key, Jira token |
| Browser | The person's session | Any of the above |

### 7.15 Budgets and usage

- All Phase 6 budget rules hold. Coding run model calls are recorded on the run through the relay (7.7).
- Each run also records worker seconds. The Usage page shows them. They cost $0 in Phase 7. GitHub Actions minutes are not tracked by Project Brain. *(Claude's call.)*
- Default caps for coding runs: 20 minutes, 40 steps, and the agent's token and cost limits.

### 7.16 Screens

- **Project screen:** GitHub section (link a repository, its default branch, Re-check, Unlink, a link to install the app) and Jira section (link a Jira project, Import from Jira).
- **Organization settings:** Jira connection (Owner only), and which worker runner is configured (read-only).
- **Task detail:** pull request card (draft, ready, approved, merged or closed, with link), live step list with commit links, Stop button, Jira ticket link, and the submission with checks' results and changed files.
- **Board:** an Approved column between In review and Done.
- **Agent activity:** latest step summary and pull request link for each run, as in 7.8.
- **Review queue:** coding submissions show the pull request link and the checks' results.

### 7.17 Records and decisions

- **ADR 0007: GitHub, workers and Jira.** Covers the GitHub App and short-lived per-repository keys, the worker ticket, the model relay through Spring, the worker's limits and network rules, merge-at-Done, and the Jira token.
- `V9` migration for every new table and column. OpenAPI updated for every new route. `docs/status.md` and known gaps updated at the end.
- A setup guide in `docs/`: creating the GitHub App, installing it, branch protection, a Jira account and token, and the local Docker setup for an 8 GB laptop.
- Phase 7 steps added to `docs/testing/browser-acceptance.md`, none marked done.

## 8. Testing

- **Worker (Python):** agent loop with a fake model and fake MCP, covering a normal finish, path safety (no writing outside the repository or into `.git`), the command allowlist, command time limit, the step and time caps, `NEEDS_INPUT`, and a prompt-injection line in a repository file and in test output that must not change the behaviour. Step summaries come from facts. Commits and pushes go only to the run branch (against a local bare git repository).
- **Spring:** repository linking, installation token requests (fake GitHub), branch, empty commit and draft pull request creation, reuse on rerun, the worker ticket (single use, expiry, wrong run), worker routes refusing other runs and ended runs, the model relay enforcing the token cap and budget, heartbeat timeout, Stop, finish with a wrong head commit, approval at a stale commit, the merge job (merged, closed, new commits after approval, merged without approval), Jira import, link and transition with a fake Jira, Jira token never returned, and RLS on every new table.
- **AI service:** the new single model call route.
- **Runners:** LocalDockerRunner with a real Docker daemon in one opt-in test (skipped when Docker is absent). GitHubActionsRunner against a fake GitHub.
- **Frontend:** repository and Jira sections, pull request card, live steps, Stop, Approved column, import.
- **End to end, once, by hand:** a real coding run on a tiny task in a dummy private repository, with a free model, through local Docker.
- **Browser:** new Part in `docs/testing/browser-acceptance.md`: link a repository, run the Backend agent, watch the draft pull request and steps live, reject with a comment, see the same pull request updated, approve, merge on GitHub, see Done, import a Jira ticket and see it marked done. Not marked passed until the developer runs it.

## 9. Left to the builder

- The allowlist proxy for local Docker, and whether Colima or Docker Desktop suits an 8 GB M1 better.
- Exact worker image contents and size, and exact command allowlists per stack.
- How the worker finds test and lint commands in a repository.
- GitHub and Jira client libraries, or plain HTTP.
- Exact polling intervals, caps and time limits, within the spirit of section 7.
- Encryption details for the Jira token.
- Screen layout, following the existing app style.
