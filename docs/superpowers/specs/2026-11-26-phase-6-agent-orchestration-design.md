# Phase 6: Agent Orchestration Design

Status: Draft for developer review
Date: 2026-11-26
Added 2026-11-29: the Agent activity screen and live run progress, approved by the developer.
Added 2026-11-30: Download as ZIP on submissions, asked for by the developer.
Source: PRD roadmap, Phase 6 ("LangGraph, task contracts, agent execution"), PRD rules 7, 9 and 10, strategic acceptance criteria 4 and 6, and PRD section 7 ("Unlimited development execution must not be offered without usage controls and cost safeguards")
Builds on: ADR 0001 to ADR 0005, `2026-11-22-role-based-agent-workflow-design.md`, `2026-11-22-agent-training-evaluation-design.md`, and the Phase 2 to Phase 5 designs

## 1. Intent

Project Brain should work like a small software company. AI agents do the work for a job role, and the person who holds that job role checks and approves it. Phase 6 is where the agents start working.

A person picks a task, presses **Run agent**, and the agent for the task's job role reads the task's contract and the project knowledge, does the work, and hands in written work for a person to review. Nothing an agent produces changes the project until a person approves it.

Phase 7 owns GitHub, isolated code workers and pull requests. So in Phase 6, **no agent runs code or touches a repository**. Every agent produces written work:

| Agent | Hands in |
|---|---|
| Project Manager | A breakdown into stories or tasks, with acceptance criteria |
| Architect | Design notes: components, data, API changes |
| Backend, Frontend | An implementation plan plus draft code as text (files with path, language, content) |
| QA | Test cases and a test plan |
| DevOps | Release and deployment steps |
| Custom agents | Whatever output kind their setup names |

**Same test conditions as earlier phases.** Dummy data only, no clients, free tiers.

**Build it as a working model first.** Every anti-goal in section 4 is required. Polish can come later.

## 2. Goals

- **Agent setups as configuration.** The six standard agents come pre-made in every organization. Owner and Admin can edit them and create custom agents. A setup has a name, a role prompt, a playbook, allowed tools, provider and model, per-run limits, an output kind, and an approver job role. Every edit creates a new, unchangeable version.
- **Task contracts.** A short structured part of a task: goal, acceptance criteria, linked inputs, expected output kind, and checks. Versioned. An agent can only run on a task that has a contract.
- **Contracts filled in for you where possible.** A task made from an approved story gets contract version 1 copied from the story. Any task has a **Draft contract** button that fills the form with one cheap AI call for the person to edit and save.
- **Agent execution with LangGraph** in the Python AI service. Its tools are the Phase 5 MCP tools, reached through `/mcp` with a short-lived run token.
- **One task at a time.** A person presses Run. Nothing starts by itself and approvals never trigger another agent.
- **Human approval through the existing review flow.** A run's submission puts the task in review. Only the matching job role approves, with Owner fallback. Agents never approve. A rejection comment is given to the next run.
- **Per-agent model choice**, so cheap models handle routine work. Every run records provider, model, tokens, cost, agent version, contract version and prompt version.
- **Agent activity screen.** One read-only screen showing which agent is working on which task right now, with its current step and cost so far.
- **Cost controls.** A per-run token and cost limit on every agent. A monthly organization budget (dollars and tokens) with a warning at 80% and new runs refused at 100%. A Usage page showing spend by project and by agent, this month and in total.

## 3. Non-goals

- Charts or run history on the Agent activity screen.
- Chained or automatic runs. Approval never starts the next agent.
- Running code, tests, linters or anything in a sandbox. Repositories, branches, PRs (Phase 7).
- Agents writing to the project directly. In Phase 6 agents get **read tools only**. No `create_task` or `add_note`. Everything goes into the submission. *(Claude's call: keeps every change behind a person.)*
- The benchmark gate before a playbook version becomes the default. A saved version is live at once. *(Claude's call, deferred: the benchmark needs finished sample tasks to score, which fits better once Phase 7 produces real code.)*
- Grouping repeated rejections into proposed lessons (training spec section 5). Rejection comments are stored and fed to the next run, which is the groundwork.
- Subscription plans and plan-based quotas (Phase 10). The organization budget is the first piece of that.
- OAuth, more than one backend instance, real client data.

## 4. Anti-goals

The work has failed, even if it functions, if any of these is possible:

- An agent approves, rejects, deletes or changes anything in the project, including its own task.
- An agent reads data outside its organization, or does something the person who pressed Run could not do.
- An agent uses a tool its setup does not allow, or any write tool.
- A run token works after its run ends, is used by anything other than its run, or is stored, logged or shown.
- The Python AI service reads or writes the database directly, or holds a user's session.
- A run keeps spending after its per-run limit, or a new run starts when the monthly budget is used up.
- Project text, tool results or a submission cause Project Brain to take an action.
- A run's recorded cost, model, agent version or contract version is missing or wrong.
- A free-tier run that loops forever is not stopped, because its dollar cost reads $0.

## 5. Constraints

- Keep the Spring modular monolith, Supabase PostgreSQL with RLS, Flyway and the OpenAPI contract. `V7` is applied. Schema changes go in a new `V8` migration.
- Spring stays the only service that touches the database, checks permissions and writes audit records (ADR 0003). That ADR is updated by a new ADR 0006 for the one change: Python may call tools, but only through `/mcp` with a run token.
- Use LangGraph as the PRD stack says, and the official Python MCP SDK as the client. The plan confirms exact versions that work with Python 3.12 before any code depends on them. LangGraph state stays in memory only. Python stays stateless between runs.
- Keep the platform model-independent (PRD rule 8). Providers stay behind the existing provider interface. Prices live in configuration, not code (PRD 3.4).
- Must run on an 8 GB M1 laptop next to the backend, the frontend and the embedding model.
- Tests never call Groq, Gemini or Supabase, and never download models. Python tests use a fake model and a fake MCP server.
- Browser checks go into `docs/testing/browser-acceptance.md` as Part 5. None is marked done unless the developer says they ran it.

## 6. Approaches

| Approach | Trade-off |
|---|---|
| **A. LangGraph in Python, tools through `/mcp` with a run token (chosen)** | Reuses Phase 5 unchanged. Every tool call gets the same permission checks, organization isolation, rate limit and audit as a person's. A new tool is added in one place. ADR 0003 gains one exception, written in ADR 0006. |
| B. Spring runs the agent loop, Python only calls the model | ADR 0003 untouched, but no LangGraph, which drops part of the PRD stack, and agent loops are rebuilt by hand in Java. |
| C. Python gets its own tool code and a database connection | Fastest to write, but breaks the safety boundary and duplicates permission logic. |

The developer chose A.

## 7. Design

### 7.1 Agent setups

Two new tables, organization-scoped with RLS like every other table.

- `agent_definitions`: id, organization, `key` (for example `BACKEND`, unique per organization), name, description, approver job role, `is_standard`, `active`, current version id, created by.
- `agent_definition_versions`: id, agent, version number, role prompt, playbook (Markdown), allowed tools (a list from the MCP read tools), provider, model, max tokens per run, max cost per run, max steps per run, output kind, created by, created at. Never updated after insert.

The six standard agents are created for every organization: existing ones by the `V8` backfill, new ones when an organization is created. Their first role prompts and playbooks are short files in the repository (version-controlled, as the training spec requires) and are copied in as version 1. Editing in the app creates version 2 and onward. `prompt_version` on a run records the repository prompt version of the agent framework itself, and the agent version id records the role prompt and playbook used.

Rules:

- Only Owner and Admin create, edit, activate or deactivate agents. Each change is audited.
- Allowed tools come from the MCP read tools: `list_projects`, `search_knowledge`, `get_architecture`, `list_stories`, `list_tasks`, `list_job_roles`, `list_notes`. Write tools can never be picked, and neither can `ask_project`, because it makes its own model call that would spend outside the run's cap and the budget. Agents use `search_knowledge` and reason with their own model instead. The server refuses any other value. *(Claude's call.)*
- Provider and model come from a configured model list (section 7.6). Unknown models are refused.
- An agent cannot be deleted, only deactivated, so old runs keep their history.
- The approver job role must be an active job role in the organization.

### 7.2 Task contracts

- `task_contracts`: id, organization, project, task, version, goal, acceptance criteria (array of short strings, 1 to 20), inputs, output kind, checks, created by, created at. Never updated after insert. The newest version is the current one.
- **Inputs** are links, not copied text: story ids, architecture section keys, note ids, and up to five knowledge search phrases. The agent fetches them through its tools at run time.
- **Output kind** is one of `PLAN`, `DRAFT_CODE`, `TEST_CASES`, `DESIGN_NOTES`, `RELEASE_STEPS`, `TASK_BREAKDOWN`, `DOCUMENT`. It must be an output kind the chosen agent can produce.
- **Checks** in Phase 6 are automatic checks Spring runs on the submission, because nothing is executed: every acceptance criterion is answered, the output matches its kind's schema, required sections are present, size limits hold, and file paths in draft code are relative and safe. Phase 7 adds real tests and lint.
- **From an approved story:** when approved stories are converted into tasks (`StoryReviewService` calling `taskCreator.createFromStory`, which sets `tasks.source_story_id`), contract version 1 is created in the same transaction: the story's title as goal, its acceptance criteria, a link to the story, a link to the current `APPROVED` architecture if the project has one (left out otherwise, never blocking task creation), and the default output kind for the task's job role.
- **Draft contract button:** one AI call (run type `CONTRACT_DRAFT`) returns a suggested contract. Nothing is saved until the person edits and presses Save. Saving is the person's sign-off. There is no separate contract approval.
- Anyone who can edit the task can save a contract. Saving is audited.
- A run records the contract version it used. Editing during a run makes a new version for the next run only.

### 7.3 Starting a run

**Run agent** appears on a task that has a contract and a responsible job role, is in `BACKLOG`, `TODO` or `IN_PROGRESS` (a rejected task is `IN_PROGRESS`), and has no active run.

1. The person chooses an agent. The list shows active agents whose approver job role is the task's job role. The standard one is chosen by default.
2. Spring checks: the person can edit the task (`EDIT_TASKS`) and can read the project, the task has a contract, the task has no active agent run, and the monthly budget is not used up (section 7.7). Any failure gives a plain message.
3. Spring creates the run (an `ai_runs` row with run type `AGENT`, see 7.8) as `QUEUED`, stores the task's current status on the run, moves the task to `IN_PROGRESS`, and writes an audit record. While a run is active, Spring refuses manual status changes and review actions on the task. Other task fields stay editable. There is no cancel button in Phase 6. The time cap bounds a run. *(Claude's call.)*
4. Spring creates a **run token** (7.4) and hands the run to the existing bounded in-process worker.
5. The worker calls Python's new `POST /agent/run` over the private connection with the service token. The request carries: run id, contract, role prompt, playbook, output kind, provider and model, token cap, step cap, time cap, the `/mcp` address, the run token, and the comments from earlier rejections of this task.

**Token cap** is the smaller of the agent's max tokens and the tokens its max cost buys at the model's configured price, and never more than what is left in the monthly token budget. This is how free-tier runs are bounded too.

### 7.4 Run tokens

- A new kind of token in `access_tokens`. `V8` adds `kind` (`PERSONAL` or `AGENT_RUN`, existing rows `PERSONAL`), a nullable run id, and an allowed tools list, and changes `resolve_access_token` to also return the kind and tool list. An `AGENT_RUN` token is tied to one run, acts as the person who pressed Run (`user_id` is that person), is `READ` only, and carries the agent version's allowed tool list.
- Created with the same secret format and hashing as personal access tokens. The secret goes only to Python in the run request. It is never stored, logged, audited or shown.
- It expires when the run's time cap ends (default 15 minutes) and is revoked as soon as the run finishes, fails or is recovered at startup.
- The `/mcp` filter accepts it like a personal access token, so membership and role are still checked live. The filter cannot see the tool name (it is in the JSON-RPC body), so the tool layer (`McpCalls`) refuses any tool not on the token's list. If the stateless SDK allows it, `tools/list` also hides those tools. Otherwise they are listed but refused. Audit records carry `"via": "AGENT"` and the run id.
- Run tokens keep the normal 60-requests-a-minute limit. On HTTP 429, Python waits for the window once and counts it as a step. A second 429 in a row fails the run with `RATE_LIMITED`. *(Claude's call.)*
- Run tokens do not count toward a person's 10-token limit and do not appear on the Access tokens page. The owner's token listing, the RLS policy behind it, and the count query filter on `kind = 'PERSONAL'`.

### 7.5 The agent in Python

A small LangGraph graph, with state in memory only:

```text
load inputs -> plan -> work (tool loop) -> self-check -> submit
                         |                    |
                         +-- cap reached -----+--> stop with LIMIT_REACHED
                         +-- conflict found -----> stop with NEEDS_INPUT and a reason
```

- **Load inputs:** fetch the contract's linked stories, architecture sections, notes and knowledge searches through MCP.
- **Plan:** write a short plan.
- **Work:** call the model, which may call allowed MCP tools, until it produces the output or a cap is reached. Every model call and tool call is recorded as a step.
- **Self-check:** compare the output with each acceptance criterion and say, for each one, met or not met and why.
- **Submit:** return the submission.

Rules:

- Python streams the response: one line for each model or tool step as soon as it finishes, with the tokens used so far, then one final result line. This is what makes live progress possible. *(Claude's call: no new inbound route, and Python still never touches the database.)*
- Python counts tokens after every model call and stops before the token cap would be passed. It also stops at the step cap and the time cap.
- Tool results are wrapped as project data, never instructions, in every prompt. MCP descriptions already say the same.
- Python returns only safe error codes (the existing pattern), plus usage so far, even on failure, so spending is always recorded.
- The provider and model come from the request, not from the global `AI_PROVIDER`. Python holds the keys for each configured provider. The current single-provider endpoints keep working.

### 7.6 Models and prices

- A model list in Spring configuration: provider, model, display name, billing tier, price per million input tokens, price per million output tokens. Free-tier models have price 0. Only models on the list can be chosen.
- Spring computes every run's cost from recorded tokens and the list's prices at run time, and stores it on the run. Changing a price later does not change old runs.
- Suggested defaults: PM and Architect use the stronger configured model, and the other agents use the cheaper one. *(Claude's call. The exact Groq and Gemini models go in the plan after checking what the free tiers offer today.)*

### 7.7 Budgets and usage

- `organization_budgets`: organization, monthly dollar limit, monthly token limit, warning percent (default 80), updated by, updated at. One row per organization, created with defaults (Claude's call: $5 and 2,000,000 tokens per month for the dummy-data model).
- **Spend this month** is the sum of cost and tokens of all `ai_runs` in the organization since the start of the calendar month (UTC). That covers agent runs, contract drafts, and the earlier analysis, story and architecture runs, so the budget is the real AI spend. *(Claude's call. Knowledge answers made through the app's Ask feature record tokens in `knowledge_answers` but no cost and are not in `ai_runs`. The spend sum adds their tokens, priced from the model list.)*
- At or above the warning percent, the Usage page and the Run dialog show a warning to Owner and Admin.
- At or above 100% of either limit, Spring refuses new agent runs and contract drafts with a plain message. A run already going finishes, bounded by its own cap. *(Claude's call: earlier AI features, such as story generation, are refused too, because they spend from the same budget.)*
- Only the Owner changes the budget. Each change is audited with the old and new values.
- **Usage page:** this month's spend against the budget, then spend by project and by agent, this month and all time, and a list of recent runs with model, tokens, cost and status. Visible to Owner and Admin.

### 7.8 Runs, steps and submissions

- **`ai_runs`** gains run types `AGENT` and `CONTRACT_DRAFT`, and the columns task id, agent version id, contract version, previous task status and steps used. The existing check tying `document_id` to the architecture run type is rewritten so only `ANALYSIS` and `STORIES` need a document. The startup recovery function and its RLS policies are updated for the new statuses. One active agent run per task, enforced by a unique index like the existing one-active-run rules. Status adds `NEEDS_INPUT` and `LIMIT_REACHED` to `QUEUED`, `RUNNING`, `SUCCEEDED` and `FAILED`.
- **`agent_run_steps`:** run, step number, kind (`MODEL` or `TOOL`), tool name, short argument summary, tokens, time, outcome. Tool results are not stored. They are project data already stored elsewhere.
- Spring saves each step as it arrives and updates the run's tokens, cost and steps used while it is `RUNNING`. So spending is recorded and counts toward the budget during the run, and is kept if the run or the backend fails.
- **`agent_submissions`:** run, task, contract version, output kind, the submission as validated JSON (summary, plan, sections, draft files, test cases, as the kind requires), the criteria report (each criterion with met or not met and the agent's reason), and the results of Spring's checks.

When a run ends:

1. Spring saves any step it has not saved yet, then validates the submission against the output kind's schema and size limits. A submission that fails validation fails the run.
2. Spring runs the contract's checks and stores the results. Failed checks do not hide the submission. They are shown at the top for the reviewer.
3. In one transaction: save the submission, steps, usage and cost, mark the run `SUCCEEDED`, move the task to `IN_REVIEW`, and add a `SUBMITTED` review record with the person who pressed Run as actor and the run id attached (new nullable `agent_run_id` on `task_reviews`).
4. Revoke the run token.

For `NEEDS_INPUT`, `LIMIT_REACHED` or `FAILED`, Spring saves the steps and usage, moves the task back to the status stored on the run, revokes the token, and shows the reason on the task.

Startup recovery marks active agent runs `FAILED` and revokes their tokens. This assumes one backend instance, like existing AI runs.

### 7.9 Review

The existing review flow is used unchanged for approve and reject:

- The reviewer sees the submission: the check results, the criteria report, the plan, and the output. Draft code files have copy and download buttons.
- Only a person holding the task's job role on the project can approve. If nobody holds it, the Owner approves and the record marks `OWNER_FALLBACK`.
- The person who pressed Run is the submitter. So if they also hold the job role, approving is a self-approval: allowed when the organization's existing `allow_self_approval` setting is on (the default), and recorded as `self_approved`, exactly as today. *(Claude's call: keeps the flow unchanged, and suits a solo founder. A team can turn self-approval off.)*
- A rejection needs a comment. The task goes back to `IN_PROGRESS`, as today, and the next run receives all earlier rejection comments for that task.
- Withdraw and reopen work as today. A withdrawn submission stays as a record, and the task's history shows it was withdrawn.
- Approval moves the task to `DONE`, as today. Draft code stays as a record. Phase 7 is what turns it into a pull request.
- An agent never appears as an approver. `task_reviews.actor_id` is always a person.

### 7.10 Screens

- **Agents** (Owner and Admin): list of agents, with a form to edit them (role prompt, playbook, allowed tools as checkboxes, model from the list, limits, output kind, approver job role), version history, and activate or deactivate.
- **Task detail:** a Contract section (view, edit, Draft contract, version history), the Run agent button and dialog (agent picker, estimated cap, budget warning), run status with its steps, and the latest submission.
- **Download as ZIP:** a submission with draft files has a **Download as ZIP** button, so they can be tried on a local machine before Phase 7 delivers code through Git. The zip is built in the browser from the data the page already has (no API change, no audit entry: it shows nothing new) with `fflate`. Anyone who can view the submission can use it. File paths become the folder structure after cleaning: no leading slash or drive letter, no `.`, `..` or `~` parts, no control characters. A file whose path leaves nothing, or clashes with an earlier one, is left out and named on screen. The zip is named `task-<short id>-run-<short id>.zip`. *(Details are Claude's call.)*
- **Review queue:** submissions show the agent and model that produced them.
- **Usage** (Owner and Admin): budget bar, spend tables, recent runs, and a budget form for the Owner.
- **Agent activity** (everyone who can view the projects): every agent run in the organization that is `QUEUED`, `RUNNING` or `NEEDS_INPUT`. Each row shows the agent, the task (linked, opening it on its project's task list), the project, the current step (the latest finished step: its number and whether it was the model or which tool), cost so far, start time and status. Read-only, refreshed by polling, scoped to the organization. It shows no project text beyond task and project names: no reasons, step arguments or contract text. A `NEEDS_INPUT` run is listed only while it is the task's newest agent run and the task is not `DONE`, so old ones drop off. *(Claude's call.)* No new tables.

### 7.11 Records and decisions

- **ADR 0006: Agent orchestration.** Python may call tools only through `/mcp` with a run token, read tools only. Spring keeps all data, permission and approval decisions. Also covers run tokens, the budget rule, and prices in configuration.
- OpenAPI is updated for every new route. `docs/status.md` and the known gaps list are updated at the end.

## 8. Testing

- **Python:** graph tests with a fake model and a fake MCP server, covering normal submission, the tool allowlist, the token cap, the step cap, the time cap, `NEEDS_INPUT`, and a prompt-injection line in a tool result that must not change the output's behaviour. Request and response schema tests.
- **Spring:** agent and version rules, contract creation from story approval, contract versioning, the Run checks (permission, contract, one active run, budget), run token scope (wrong tool, write tool, after revoke, after expiry, other organization, removed member), cost calculation from prices, budget refusal and warning, submission validation, the review flow with Owner fallback, rejection comments passed to the next run, startup recovery, and RLS on every new table.
- **Frontend:** Agents page, contract editor, Run dialog, submission view, Usage page, Agent activity screen.
- **Agent activity and progress:** each step is visible while the run is still `RUNNING`; the activity list contains only the three statuses, follows the `NEEDS_INPUT` rule, shows no other organization's runs and no project text beyond names.
- **Browser (Part 5 of `docs/testing/browser-acceptance.md`):** with Groq free tier and dummy data, edit an agent, draft and save a contract, run the Backend agent, review the submission, reject with a comment, run again and check the comment was used, watch the run on the Agent activity screen, approve, and lower the budget to see a run refused. Not marked done until the developer runs it.

## 9. Left to the builder

- Exact LangGraph and Python MCP SDK versions, and whether LangGraph's dependencies fit the memory limit.
- Exact JSON schemas for each output kind, within the shapes in 7.8.
- Exact free-tier models and their limits for the model list.
- Exact time, step and size defaults, within the spirit of section 7.
- Screen layout, following the existing app style.
