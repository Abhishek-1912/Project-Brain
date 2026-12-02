# Phase 10: Plans, Limits, Tenant Onboarding and the Platform Console Implementation Plan

> **For agentic workers:** REQUIRED SUB-SKILL: Use superpowers:subagent-driven-development (recommended) or superpowers:executing-plans to implement this plan task-by-task. Steps use checkbox (`- [ ]`) syntax for tracking.

**Goal:** Every organization has a plan and a subscription status, limits are enforced where work happens, a trial ends into read-only, new organizations start on a trial, and only a platform operator can open a console that manages all of it without seeing project data.

**Architecture:** A new `plans` module owns plans, subscriptions, usage counting and two small `api` interfaces (`PlanLimits`, `OrganizationAccess`) that other modules call at the point of use, the same shape as `SpendGuard`. A new `platform` module owns the operator check, the console and the platform audit log; it reaches across organizations only through narrow `SECURITY DEFINER` functions, the pattern ADR 0009 used for the client portal. One migration, `V14`.

**Tech Stack:** Java 17, Spring Boot 4.2, JdbcClient, Flyway, Testcontainers, PostgreSQL RLS; React, TypeScript, TanStack Query, Tailwind, Vitest.

**Spec:** `docs/superpowers/specs/2026-12-02-phase-10-saas-plans-design.md`

## Global Constraints

- Work in worktree `.claude/worktrees/vigorous-montalcini-51ccac` on branch `claude/phase-10-design`. `frontend/node_modules` is already installed. Commit each task when its tests pass; do not push. Never read, print or commit `.env`. Never copy or commit `docs/product/`.
- Dummy data only. Tests never call Supabase, a payment gateway, GitHub, Jira or a model.
- Schema changes go only in `V14__plans_and_platform.sql`. It is created in Task 1 and later tasks add to it; this is allowed because `V14` is applied nowhere until after the build. Do not edit earlier migrations. Do not apply anything to Supabase.
- New modules `com.projectbrain.plans` and `com.projectbrain.platform`. Add `"plans"` and `"platform"` to `ArchitectureTest.MODULES`. Cross-module calls only through `api` packages.
- **An organization with no subscription row is unlimited and writable** (it is treated as `INTERNAL`). Many existing tests seed organizations with plain SQL and have no row; they must keep passing unchanged. Organizations created through the API always get a row (tested in Task 3).
- No new permission. `GET /subscription` needs `VIEW`; the Plan and usage page needs `MANAGE_PROJECTS` (Owner and Admin). The console has no organization permission: it needs a platform operator.
- Routes: customer routes under `/api/v1/organizations/{orgId}`, console routes under `/api/v1/platform`. A non-operator gets `404` "Not found." on every console route.
- Months and counting periods use `Asia/Kolkata` (a calendar month for per-month limits). Money is `BigDecimal`; AI limits are US dollars and tokens like the existing budget.
- Plan keys: `INTERNAL`, `STARTER`, `TEAM`, `BUSINESS`, `ENTERPRISE`. Status: `TRIAL`, `ACTIVE`, `SUSPENDED`, `CANCELLED`. Limit keys (also the override keys): `members`, `projects`, `aiMonthlyUsd`, `aiMonthlyTokens`, `agentRunsPerMonth`, `storageMb`, `integrations`, `concurrentCodingRuns`. Empty (null) means unlimited. In an override object a key that is present wins, and a present key with null means unlimited; an absent key uses the plan.
- Seeded plan values (data, editable in the console):

  | Plan | members | projects | aiMonthlyUsd | aiMonthlyTokens | agentRunsPerMonth | storageMb | integrations | concurrentCodingRuns | price per month |
  |---|---|---|---|---|---|---|---|---|---|
  | `INTERNAL` | null | null | null | null | null | null | null | null | none |
  | `STARTER` | 3 | 3 | 5.00 | 2000000 | 50 | 500 | 1 | 1 | 999 |
  | `TEAM` | 10 | 15 | 25.00 | 10000000 | 500 | 5000 | 3 | 2 | 4999 |
  | `BUSINESS` | 50 | null | 100.00 | 50000000 | 5000 | 50000 | 10 | 5 | 19999 |
  | `ENTERPRISE` | null | null | null | null | null | null | null | null | none |

- Messages (exact):
  - read-only team write `403` code `ORGANIZATION_READ_ONLY`: "This organization's plan is not active. You can view your data but not change it. Ask the platform owner."
  - read-only portal write `403` code `ORGANIZATION_READ_ONLY`: "This account is read-only right now. Please contact <the organization's name>."
  - limit reached `409` code `PLAN_LIMIT_REACHED`: "Your plan allows <n> <things>. Ask the platform owner to change your plan." with `<things>` one of `members`, `projects`, `agent runs this month`, `MB of documents`, `integrations`, `coding runs at once`; the response also carries `limit` (the key) and `used`.
  - creation closed `403` code `ORGANIZATIONS_CLOSED`: "New organizations are not open right now."
  - second trial `409` code `TRIAL_LIMIT`: "You already have a trial organization."
  - budget above the plan ceiling `422`: "Your plan allows an AI budget of up to <ceiling>."
- Audit: in the organization's log, `PLAN_CHANGED` (metadata: old and new plan key, old and new status, source `PLATFORM`; never the note). Platform audit actions: `PLATFORM_ORGANIZATIONS_VIEWED`, `PLATFORM_SUBSCRIPTION_CHANGED`, `PLATFORM_PLAN_CHANGED`, `PLATFORM_SETTINGS_CHANGED`. Metadata never holds a note or any customer data.
- Every new route goes into `docs/api/openapi.yaml` in the task that adds it, by hand: paths before the line `components:`, schemas appended at the end of the file, following the part C entries (tag `Platform` for the console, `Plans` for the customer routes). `ContractRoutesTest` fails until every route is listed.
- Browser checks go into a new Part 13 of `docs/testing/browser-acceptance.md`, placed before "Records" (Records becomes Part 14, the smoke test Part 15, with their steps renumbered after the new ones; update the one reference to the smoke test in `docs/deployment/go-live.md`). Never mark a step done.

## Review Focus

1. Two requests at once for the last slot of a limit (the last project, the last member invite): exactly one succeeds and the other gets `PLAN_LIMIT_REACHED`. (Tasks 5 and 6.)
2. A read-only organization refuses a write on every path: the team API under each write permission, a method that writes while holding only `VIEW` (for example recording a knowledge answer), an MCP write tool, an agent or coding run start, and a portal decision; yet a run already running finishes, a gateway payment that already happened is still recorded, and every read still works. (Task 4.)
3. The console returns no project data and is invisible to non-operators: `404` on every route, the database functions refuse a non-operator too, and an organization member or a portal client cannot read the platform tables. (Task 7.)
4. The developer's own organization and every SQL-seeded test organization is never limited or made read-only, before and after a plan change on other organizations. (Tasks 2, 4, 5 and 6.)
5. The trial rule: a second trial organization is refused, a trial that ended still counts, an operator is exempt, and closing creation stops everyone else but not operators. A plan downgrade never removes anything and the effective AI budget follows the plan ceiling at once and reverses when the plan is raised. (Tasks 3 and 6.)

---

### Task 1: V14 schema, helper functions and the modules

**Files:**
- Create: `backend/src/main/resources/db/migration/V14__plans_and_platform.sql`, `backend/src/test/java/com/projectbrain/PlansSchemaTest.java`, `backend/src/test/java/com/projectbrain/support/PlansApiTestBase.java`
- Modify: `backend/src/test/java/com/projectbrain/ArchitectureTest.java`

**Interfaces:**
- Follow `V12` and `V13` for composite keys, `ENABLE` and `FORCE` RLS, the `organization_id = brain.current_org_id()` policy, `version bigint` on editable rows, and `SET search_path = ''` on every function.
- `plans(key text PK, name, active boolean, price_monthly numeric(14,2), price_yearly numeric(14,2), members int, projects int, ai_monthly_usd numeric(10,2), ai_monthly_tokens bigint, agent_runs_per_month int, storage_mb int, integrations int, concurrent_coding_runs int, updated_at, version bigint)`; every limit column nullable and `>= 0`; seeded as in Global Constraints. Not organization-scoped; `brain_app` gets `SELECT` only (so the app can read plan limits), writes only through console functions.
- `organization_subscriptions(organization_id uuid PK FK, plan_key FK to plans, status CHECK IN ('TRIAL','ACTIVE','SUSPENDED','CANCELLED'), trial_ends_at timestamptz, current_period_ends_at timestamptz, limit_overrides jsonb NOT NULL DEFAULT '{}', note text <= 500, updated_by uuid, updated_at, version bigint)`. RLS forced with the tenant policy for `brain_app` (`SELECT, INSERT, UPDATE`). Backfill: every existing organization gets `INTERNAL` and `ACTIVE`.
- `platform_operators(user_id uuid PK FK profiles, added_at, note)`, `platform_settings(singleton boolean PK DEFAULT true CHECK (singleton), organizations_open boolean NOT NULL DEFAULT true, trial_days int NOT NULL DEFAULT 14 CHECK (trial_days BETWEEN 1 AND 365), max_trial_orgs_per_user int NOT NULL DEFAULT 1 CHECK (>= 1), updated_by, updated_at, version bigint)` seeded with one row, `platform_audit_events(id uuid PK, actor_id FK profiles, action text, target_organization_id uuid, metadata jsonb, created_at)`. **No grant to `brain_app` on these three tables.**
- Functions (`SECURITY DEFINER`, `SET search_path = ''`, `REVOKE ALL FROM PUBLIC`, `GRANT EXECUTE TO brain_app`):
  - `brain.organization_writable(p_org uuid) RETURNS boolean`: true when there is no subscription row, or status `ACTIVE`, or status `TRIAL` with `trial_ends_at > now()`; false otherwise.
  - `brain.platform_is_operator() RETURNS boolean`: whether `brain.current_user_id()` is in `platform_operators`.
  - `brain.platform_public_settings() RETURNS TABLE (organizations_open boolean, trial_days int, max_trial_orgs_per_user int)`: readable by any signed-in user (not sensitive).
- `brain_migrator` policies: add read-only `FOR SELECT TO brain_migrator` policies on the tables the later console functions count (`organization_members`, `organization_invites`, `projects`, `ai_runs`, `requirement_documents`, `jira_connections`, `project_repositories`, `organizations`, `profiles`) limited to callers for whom `brain.platform_is_operator()` is true; the exact list is finished in Task 7. Existing `brain_migrator` policies from `V11` to `V13` stay as they are.
- `support/PlansApiTestBase` extends `CommercialApiTestBase` and adds `seedSubscription(Org o, String planKey, String status, String trialEndsAtIsoOrNull)`, `seedOperator(UUID user)` and `setOverrides(Org o, String json)` (plain admin SQL).

- [ ] **Step 1:** Write failing `PlansSchemaTest` (extend `TeamApiTestBase`, connect as `brain_app` like `ProfitabilitySchemaTest`): RLS forced on `organization_subscriptions`; it hides another organization's rows; `brain_app` can read `plans` but cannot insert, update or delete them; `brain_app` cannot select from `platform_operators`, `platform_settings` or `platform_audit_events` (permission denied); a status outside the four is a check violation; `organization_writable` is true with no row, true for `ACTIVE`, true for a `TRIAL` ending tomorrow, false for a `TRIAL` that ended yesterday, false for `SUSPENDED` and `CANCELLED`; `platform_is_operator` is false for a normal user and true after `seedOperator`; `platform_public_settings` returns `true, 14, 1` and works for a non-operator; a portal context (only `app.current_client_id` set) reads zero `organization_subscriptions` rows; the seeded plans have the values in Global Constraints. Add `"plans"` and `"platform"` to `ArchitectureTest.MODULES`.
- [ ] **Step 2:** Run `cd backend && ./mvnw -q test -Dtest=PlansSchemaTest`. Expected: FAIL.
- [ ] **Step 3:** Write the migration and the test base.
- [ ] **Step 4:** Run `./mvnw -q verify`. Expected: all pass, including every existing test (they seed organizations without a subscription row).
- [ ] **Step 5:** Commit `feat: add plans and platform schema`.

### Task 2: The plans module core

**Files:**
- Create in `backend/src/main/java/com/projectbrain/plans/`: `PlanStore.java`, `SubscriptionStore.java`, `SubscriptionService.java`, `UsageQueries.java`, `SubscriptionController.java`, `SubscriptionInitializer.java`, `PlanLimitsImpl.java`, `OrganizationAccessImpl.java`, `api/PlanLimits.java`, `api/OrganizationAccess.java`
- Modify: `shared/web/ForbiddenException.java` and `shared/web/ProblemHandler.java` (add an optional `code`, like `ConflictException`), `docs/api/openapi.yaml`
- Test: `SubscriptionApiTest.java`, `PlanLimitsTest.java`

**Interfaces:**
- `plans.api.PlanLimits` (must run inside an organization transaction):
  - `void require(UUID orgId, Limit limit)`: refuses with `PLAN_LIMIT_REACHED` when current usage is already at or above the limit, after locking the organization's subscription row (`SELECT ... FOR UPDATE`) so two requests at once cannot both pass. An organization with no row, or an unlimited limit, is never refused.
  - `void requireStorage(UUID orgId, long addedBytes)`: refuses when used plus `addedBytes` would exceed `storageMb`.
  - `Optional<BigDecimal> aiCeilingUsd(UUID orgId)` and `Optional<Long> aiCeilingTokens(UUID orgId)`: the effective ceilings (empty means unlimited).
  - `enum Limit { MEMBERS, PROJECTS, AGENT_RUNS, INTEGRATIONS, CODING_RUNS }` (storage and AI have their own methods).
- `plans.api.OrganizationAccess`: `boolean writable(UUID orgId)` and `void requireWritable(UUID orgId)` (throws `ForbiddenException` code `ORGANIZATION_READ_ONLY` with the team message). Both call `brain.organization_writable`.
- `UsageQueries` counts, all read-only SQL in the `plans` module (a ruling to record in ADR 0012: counting reads the owning modules' tables directly, because an `api` per module for counting would be six interfaces): members = `organization_members` plus pending `organization_invites` (not accepted, not cancelled, not expired); projects = `projects` with status `ACTIVE`; agent runs this month = `ai_runs` with `run_type = 'AGENT'` created in the current India calendar month (this includes QA runs); storage = sum of `requirement_documents.size_bytes`; integrations = `jira_connections` (0 or 1) plus `project_repositories`; coding runs at once = the `ai_runs` rows that are coding runs (identify them the way `delivery`'s `CodingRunService.isCodingRun` does) with status `QUEUED` or `RUNNING`.
- Effective limit = the override value when the key is present in `limit_overrides` (null means unlimited), else the plan's value.
- `SubscriptionInitializer implements OrganizationInitializer`: inserts the subscription row (`STARTER`, `TRIAL`, `trial_ends_at = now() + trial_days`, reading `brain.platform_public_settings()`) when an organization is created.
- `GET /subscription` (`VIEW`) returns `{planKey, planName, status, effectiveStatus, trialEndsAt, readOnly, limits: [{limit, label, max, used}]}` where `effectiveStatus` is `TRIAL_ENDED` for a trial past its date, `max` is null when unlimited, and an organization with no row reports plan `INTERNAL`, status `ACTIVE`.

- [ ] **Step 1:** Write failing tests (extend `PlansApiTestBase`). `SubscriptionApiTest`: an API-created organization has a `STARTER` `TRIAL` row ending in 14 days; a SQL-seeded organization with no row reports `INTERNAL` and `ACTIVE`; a trial past its date reports `TRIAL_ENDED` and `readOnly: true`; usage numbers match what was created; an override replaces a limit and a null override means unlimited; any member can read it, a non-member gets `403`/`404` like other organization routes. `PlanLimitsTest`: `require` allows below the limit and refuses at it with the exact message, `limit` and `used`; unlimited and `INTERNAL` are never refused; the documents-size check refuses when used plus the new size is over; two threads asking for the last slot: exactly one passes (use `ExecutorService` like `PaymentApiTest`).
- [ ] **Step 2:** Run `./mvnw -q test -Dtest='SubscriptionApiTest,PlanLimitsTest'`. Expected: FAIL.
- [ ] **Step 3:** Implement and add the route and schemas to `docs/api/openapi.yaml`.
- [ ] **Step 4:** Run `./mvnw -q verify`. Expected: all pass.
- [ ] **Step 5:** Commit `feat: add plans, subscriptions and usage`.

### Task 3: Onboarding

**Files:**
- Create in `plans/`: `OrganizationCreationCheck.java`, `plans/api/OrganizationCreation.java`
- Modify: `organization/OrganizationService.java` (call the check before creating), `backend/src/main/resources/db/migration/V14__plans_and_platform.sql` (add `brain.trial_organizations_created_by(p_user uuid) RETURNS integer`)
- Test: `OnboardingApiTest.java`

**Interfaces:**
- `plans.api.OrganizationCreation.requireAllowed(UUID userId)`: reads `brain.platform_public_settings()`; if `organizations_open` is false and the user is not an operator, throws `ForbiddenException` code `ORGANIZATIONS_CLOSED`; otherwise, unless the user is an operator, counts organizations the user **created** whose subscription is `TRIAL` (including ended trials) with `brain.trial_organizations_created_by` and throws `ConflictException` code `TRIAL_LIMIT` when the count is at or above `max_trial_orgs_per_user`. It must run before the organization is created, outside an organization transaction.
- `brain.trial_organizations_created_by(p_user)`: `SECURITY DEFINER`, counts `organization_subscriptions` joined to `organizations.created_by = p_user` with status `TRIAL`; granted to `brain_app`.

- [ ] **Step 1:** Write failing `OnboardingApiTest`: the first organization of a person is created on a trial; the second is refused with `TRIAL_LIMIT`; a trial that has ended still counts; an organization an operator moved to `ACTIVE` no longer counts; setting `organizations_open` to false (admin SQL on `platform_settings`) refuses a normal user with `ORGANIZATIONS_CLOSED`; an operator can still create; an operator is exempt from the trial limit; the created organization's creator is Owner as before; changing `trial_days` (admin SQL) changes the new trial's end date.
- [ ] **Step 2:** Run `./mvnw -q test -Dtest=OnboardingApiTest`. Expected: FAIL.
- [ ] **Step 3:** Implement.
- [ ] **Step 4:** Run `./mvnw -q verify`. Expected: all pass (existing organization-creation tests use fresh users, so they stay on the one-trial rule; fix any that create several organizations with one user by giving the later ones an `ACTIVE` row through SQL).
- [ ] **Step 5:** Commit `feat: add organization onboarding rules`.

### Task 4: The read-only rule

**Files:**
- Modify: `organization/api/OrgTx.java` (refuse non-`VIEW` permissions on a read-only organization), the write paths found below, `backend/src/main/resources/db/migration/V14__plans_and_platform.sql` (portal functions)
- Test: `ReadOnlyApiTest.java`

**Interfaces:**
- `OrgTx.inOrgAs`, after the membership and role check and after setting the organization, calls `OrganizationAccess.requireWritable(orgId)` when `required != Permission.VIEW`. Organization creation (which uses `asUser`) is untouched.
- Every method that writes while holding only `VIEW` calls `OrganizationAccess.requireWritable` itself. Find them by reading every `inOrg(..., Permission.VIEW, ...)` call that inserts or updates (start with `knowledge/KnowledgeAskService`, which records answers; also review comments, task submissions by members, and the agent and test flows) and list them in the task's commit message.
- MCP write tools (`mcp/WriteTools.java`) call `requireWritable` for the token's organization; so do agent run starts (`AgentRunService.start`, `startQa`), coding run starts, and the worker entry points that start new work. A run that is already `QUEUED` or `RUNNING` is allowed to finish: its completion and spend recording go through `withOrgContext`, which is not refused.
- Portal: the `SECURITY DEFINER` functions that record a portal write (`portal_decide_scope`, `portal_decide_release`, `portal_decide_contract`, `portal_create_payment_order`) return a `READ_ONLY` result when `brain.organization_writable(organization)` is false, and Spring maps it to the portal message in Global Constraints (use the organization name the portal already has). `record_gateway_payment` is **not** changed: a payment that already happened is still recorded.

- [ ] **Step 1:** Write failing `ReadOnlyApiTest` (extend `PlansApiTestBase`, seed `SUSPENDED`, `CANCELLED` and an ended `TRIAL` as separate cases): a create project, a create task, an invite, an upload, a settings change and a cost entry (one per write permission) each give `403` `ORGANIZATION_READ_ONLY` with the exact message; a knowledge question (writes under `VIEW`) is refused; an MCP `create_task` call is refused; an agent run start and a coding run start are refused; a portal scope decision and a payment order are refused with the portal message; **reads still work** (list projects, tasks, invoices, reports, the subscription); a run seeded as `RUNNING` can still complete and record its spend; a gateway payment for an existing order is still recorded; an `ACTIVE` organization, an unexpired `TRIAL`, an `INTERNAL` one and one with no row are all writable.
- [ ] **Step 2:** Run `./mvnw -q test -Dtest=ReadOnlyApiTest`. Expected: FAIL.
- [ ] **Step 3:** Implement.
- [ ] **Step 4:** Run `./mvnw -q verify`. Expected: all pass.
- [ ] **Step 5:** Commit `feat: make organizations read-only when the plan is not active`.

### Task 5: Limits for members, projects and integrations

**Files:**
- Modify: `organization/InviteService.java` (`create`), `project/ProjectService.java` (`create`, and `update` when a project changes from `ARCHIVED` to `ACTIVE`), `delivery/JiraService.java` (`connect`), `delivery/RepositoryService.java` (`link`)
- Test: `MemberProjectLimitsApiTest.java`, `IntegrationLimitsApiTest.java`

**Interfaces:**
- Each of those methods calls `PlanLimits.require(orgId, Limit.MEMBERS | PROJECTS | INTEGRATIONS)` inside its existing organization transaction, before it writes. Accepting an invite is **not** checked (it was counted when created). Archiving, unlinking and disconnecting need no check and free the slot.

- [ ] **Step 1:** Write failing tests (extend `PlansApiTestBase`, `STARTER` active organizations with `setOverrides` for small numbers): inviting is allowed below and refused at the limit counting members plus pending invites, with the exact message and `limit`/`used`; accepting a pending invite at the limit still works; creating a project is refused at the limit, archiving one frees a slot, and un-archiving over the limit is refused; Jira connect and a repository link are refused at the integrations limit (Jira counts 1, each linked project counts 1), and disconnecting or unlinking frees the slot; an `INTERNAL` organization is never refused; **two invites or two projects at once for the last slot: exactly one succeeds**; a plan change that lowers a limit below current usage removes nothing and only blocks the next addition.
- [ ] **Step 2:** Run `./mvnw -q test -Dtest='MemberProjectLimitsApiTest,IntegrationLimitsApiTest'`. Expected: FAIL.
- [ ] **Step 3:** Implement.
- [ ] **Step 4:** Run `./mvnw -q verify`. Expected: all pass.
- [ ] **Step 5:** Commit `feat: enforce member, project and integration limits`.

### Task 6: Limits for runs, storage and the AI budget

**Files:**
- Modify: `agent/AgentRunService.java` (`start`, `startQa`), the coding run start in `delivery/` (find where a coding run's `ai_runs` row is created), `requirement/RequirementService.java` (`upload`), `agent/BudgetService.java` and `agent/UsageController.java` (budget read and update)
- Test: `RunLimitsApiTest.java`, `StorageLimitApiTest.java`, `AiCeilingApiTest.java`

**Interfaces:**
- Agent run starts and coding run starts call `PlanLimits.require(orgId, Limit.AGENT_RUNS)`; a coding run start also calls `require(orgId, Limit.CODING_RUNS)`; both run before the run row is created. A retry creates a new run row and counts again; a run already queued is not counted again when a worker picks it up.
- `RequirementService.upload` calls `requireStorage(orgId, file.getSize())`.
- `BudgetService` (and so `SpendGuard`) uses the effective budget: `min(saved setting, plan ceiling)` for dollars and for tokens, worked out when read from `PlanLimits.aiCeilingUsd` and `aiCeilingTokens`. The saved setting is never rewritten. `PUT /budget` above a ceiling is refused with the `422` message in Global Constraints. The usage page response carries the effective numbers.

- [ ] **Step 1:** Write failing tests. `RunLimitsApiTest`: agent runs are refused at the monthly limit (count rows in `ai_runs` of type `AGENT` created this India month; a run created last month does not count) and a `QA` run counts; a coding run is refused when the concurrent limit is reached and allowed again when one finishes; a retry counts again; **two starts at once for the last run: exactly one succeeds**; `INTERNAL` is never refused. `StorageLimitApiTest`: an upload that would take the total over `storageMb` is refused with the `MB of documents` message, one that fits is allowed. `AiCeilingApiTest`: with a `STARTER` ceiling of $5 and an Owner setting of $10, the usage page shows an effective $5; raising the plan to `TEAM` makes it $10 again without any change to the saved setting; saving $50 on `STARTER` is refused with the exact message; saving $3 is allowed; the spend guard stops at the effective budget.
- [ ] **Step 2:** Run `./mvnw -q test -Dtest='RunLimitsApiTest,StorageLimitApiTest,AiCeilingApiTest'`. Expected: FAIL.
- [ ] **Step 3:** Implement.
- [ ] **Step 4:** Run `./mvnw -q verify`. Expected: all pass.
- [ ] **Step 5:** Commit `feat: enforce run, storage and AI budget limits`.

### Task 7: The platform console backend

**Files:**
- Create in `backend/src/main/java/com/projectbrain/platform/`: `PlatformTx.java`, `PlatformController.java`, `PlatformService.java`, `PlatformViews.java`
- Modify: `backend/src/main/resources/db/migration/V14__plans_and_platform.sql` (console functions and the final `brain_migrator` policy list), `docs/api/openapi.yaml`
- Test: `PlatformConsoleApiTest.java`, `PlatformIsolationTest.java`

**Interfaces:**
- `PlatformTx.asOperator(Supplier<T> work)`: one transaction that sets only `app.current_user_id` (never the organization), checks `brain.platform_is_operator()`, and throws `NotFoundException("Not found.")` for a non-operator. Every console function checks the operator again inside the database.
- Console `SECURITY DEFINER` functions (each writes a `platform_audit_events` row in the same transaction; the ones that change an organization also insert `PLAN_CHANGED` into that organization's `audit_events` with source `PLATFORM`):
  - `brain.platform_organizations()` returning, per organization: id, name, slug, created date, the display name and email of each user with role `OWNER` (as a JSON array), plan key, status, trial end, overrides, version, and usage (members, pending invites, projects, agent runs this month, storage MB, integrations, AI cost this month in US dollars from `ai_runs.cost_usd`). Fixed number of queries; no per-organization loop in Java. Writes `PLATFORM_ORGANIZATIONS_VIEWED`.
  - `brain.platform_update_subscription(p_org, p_plan_key, p_status, p_trial_ends_at, p_overrides jsonb, p_note, p_version)`: version-checked (returns `STALE` on a mismatch), validates the plan key and status, writes `PLATFORM_SUBSCRIPTION_CHANGED` and `PLAN_CHANGED`.
  - `brain.platform_plans()`, `brain.platform_update_plan(p_key, ...)` (limits, display prices, active; version-checked; writes `PLATFORM_PLAN_CHANGED`).
  - `brain.platform_settings_get()`, `brain.platform_settings_update(...)` (version-checked; bounds as in the table; writes `PLATFORM_SETTINGS_CHANGED`).
  - `brain.platform_audit(p_limit)` newest first, at most 200 rows.
- Routes (all through `PlatformTx`): `GET /platform/me` (200 `{operator: true}`, `404` for a non-operator), `GET /platform/organizations?status=&plan=`, `PUT /platform/organizations/{orgId}/subscription`, `GET /platform/plans`, `PUT /platform/plans/{key}`, `GET /platform/settings`, `PUT /platform/settings`, `GET /platform/audit`.

- [ ] **Step 1:** Write failing tests (extend `PlansApiTestBase`). `PlatformConsoleApiTest`: an operator lists organizations with correct usage numbers and the Owner's name and email; filters by status and plan work; changing plan, status, trial end, overrides and note with the right version works and a stale version gives `409`; the change appears in that organization's own audit log as `PLAN_CHANGED` without the note, and in the platform audit; opening the list writes `PLATFORM_ORGANIZATIONS_VIEWED`; editing a plan's limits changes what an organization on it is allowed; settings changes are bounds-checked (trial days 1 to 365, trials per user at least 1) and audited; moving a trial organization to `ACTIVE` makes it writable. `PlatformIsolationTest`: a non-operator (Owner, Admin, Member, a portal client and a stranger) gets `404` on every console route; calling each console function directly as `brain_app` without being an operator is refused; `brain_app` cannot select from `platform_operators`, `platform_settings` or `platform_audit_events`; the columns the list function returns are exactly the documented ones (assert the column names, so no project data can slip in); an organization member cannot read the platform audit.
- [ ] **Step 2:** Run `./mvnw -q test -Dtest='PlatformConsoleApiTest,PlatformIsolationTest'`. Expected: FAIL.
- [ ] **Step 3:** Implement and add routes and schemas to `docs/api/openapi.yaml`.
- [ ] **Step 4:** Run `./mvnw -q verify`. Expected: all pass.
- [ ] **Step 5:** Commit `feat: add the platform console`.

### Task 8: Screens for customers: banner, plan and usage

**Files:**
- Create in `frontend/src/features/plans/`: `usePlans.ts`, `PlanBanner.tsx`, `PlanUsagePage.tsx`, `Plans.test.tsx`
- Modify: `frontend/src/components/AppLayout.tsx` (banner under the header; a **Plan** link when `can('MANAGE_PROJECTS')`), `frontend/src/AppRoutes.tsx` (`orgs/:orgId/plan`), `frontend/src/features/organizations/CreateOrganizationPage.tsx` (show the server message for `ORGANIZATIONS_CLOSED` and `TRIAL_LIMIT`), `frontend/src/api/schema.d.ts` (`npm run api:types`)

**Interfaces:**
- `useSubscription(orgId)` wraps `GET /subscription`. `PlanBanner` shows "Trial ends in N days" when the trial ends within 7 days, and "This organization is read-only. Ask the platform owner." when `readOnly`; nothing otherwise. `PlanUsagePage` shows plan name, status, trial end, and each limit as "used of max" with a bar, "Unlimited" when `max` is null.
- Limit and read-only messages already arrive as the server's `detail`; confirm the create project dialog, the invite dialog and the upload dialog show it (add `errorText` where one does not).

- [ ] **Step 1:** Write failing `Plans.test.tsx` (use `serve`, `json`, `renderAt`, `BASE` from `features/quality/testSupport`, mock `../../auth/supabase` and `../../auth/AuthProvider` as `Reports.test.tsx` does): the banner shows the days left within 7 days and not before; it shows the read-only text for `readOnly: true`; the usage page shows "2 of 3" with a bar and "Unlimited" for a null max; a `409 PLAN_LIMIT_REACHED` from creating a project shows the server message in the dialog; the **Plan** link shows for an Admin and not for a Member; the create organization page shows the `TRIAL_LIMIT` message.
- [ ] **Step 2:** Run `cd frontend && npx vitest run src/features/plans`. Expected: FAIL.
- [ ] **Step 3:** Implement.
- [ ] **Step 4:** Run `npm test -- --run && npm run lint && npm run build`. Expected: all pass.
- [ ] **Step 5:** Commit `feat: add the plan banner and the plan and usage page`.

### Task 9: Screens for the platform console

**Files:**
- Create in `frontend/src/features/platform/`: `usePlatform.ts`, `PlatformPage.tsx`, `OrganizationsTab.tsx`, `PlansTab.tsx`, `SettingsTab.tsx`, `AuditTab.tsx`, `Platform.test.tsx`
- Modify: `frontend/src/AppRoutes.tsx` (`/platform`, outside the organization layout), `frontend/src/components/AppLayout.tsx` or the header (a **Platform** link shown only when `GET /platform/me` succeeds), `frontend/src/api/schema.d.ts`

**Interfaces:**
- `usePlatformMe()` treats a `404` as "not an operator" (no error shown). The console has four tabs: **Organizations** (table with plan, status, trial end and usage, filters by status and plan, and a detail panel to change plan, status, trial end, overrides as small number fields with an "Unlimited" option, and a note; sends the version), **Plans** (edit limits and display prices), **Settings** (the three settings), **Audit** (list). A non-operator who opens `/platform` sees "Not found."

- [ ] **Step 1:** Write failing `Platform.test.tsx`: the Platform link shows only when the `me` call succeeds; a non-operator at `/platform` sees "Not found."; the organizations table shows usage and the Owner's name and email; saving a change sends the version and the chosen plan and status; a stale `409` message shows; a limit left empty is sent as "unlimited" (null) and a blank field means "use the plan"; the settings form rejects a trial of 0 days with the server message; the audit tab lists actions without any note text.
- [ ] **Step 2:** Run `npx vitest run src/features/platform`. Expected: FAIL.
- [ ] **Step 3:** Implement.
- [ ] **Step 4:** Run `npm test -- --run && npm run lint && npm run build`. Expected: all pass.
- [ ] **Step 5:** Commit `feat: add the platform console screens`.

### Task 10: Private deployment guide and decision records

**Files:**
- Create: `docs/deployment/private-deployment.md`, `docs/decisions/0012-saas-plans-and-platform.md`, `docs/decisions/0013-private-deployment.md`

**Interfaces:**
- `private-deployment.md` builds on `docs/deployment/go-live.md` and does not repeat it. It covers: what is per customer (their own Supabase project and storage, domain, environment variables including their AI provider keys and GitHub App); the one-time role bootstrap; creating the first Owner (open organization creation, sign up, create the organization, then close creation and turn Supabase sign-up off); the instance's plan (every organization on `INTERNAL`, or limits the customer's operator sets; how to add the customer's operator with `insert into brain.platform_operators (user_id, note) values ('<user id>', 'customer admin');`); how an upgrade is done (try on a throwaway project first, back up, merge to `main`, the backend applies migrations); backup and restore; a checklist; and a plain list of what is not automated.
- ADR 0012 covers: plans and subscriptions as data; the "no row means unlimited and writable" rule and why; limit checks at the point of use through `PlanLimits` and why triggers and a URL filter were rejected; counts read as SQL in `plans` (the ruling); the read-only rule in `OrgTx` plus explicit calls, its exceptions (in-progress runs, an already-made payment) and the portal effect; the effective AI budget; onboarding (open switch, trials per creator); the operator model (a table with no app grants, `404` for others, database functions checking again, platform audit, `PLAN_CHANGED` in the customer's log); consequences (no payments yet, one-way operator adding by SQL, no ownership transfer). ADR 0013 covers private deployment as documentation only and why automation was deferred.

- [ ] **Step 1:** Write the three documents.
- [ ] **Step 2:** Read `docs/deployment/go-live.md` and check that every command and name in `private-deployment.md` matches it. Expected: no mismatch.
- [ ] **Step 3:** Commit `docs: add the private deployment guide and Phase 10 decision records`.

### Task 11: Records and acceptance

**Files:**
- Modify: `docs/status.md`, `docs/testing/browser-acceptance.md`, `docs/deployment/go-live.md` (the smoke test Part number), `docs/api/openapi.yaml` (check only)

**Interfaces:**
- New browser Part 13 before "Records":
  1. Add yourself as an operator with the SQL statement in the private deployment guide, then open **Platform**.
  2. As a normal user check there is no Platform link and `/platform` shows "Not found."
  3. Create a new organization as a second user and see it start on a 14-day trial.
  4. Try to create a second one and see the trial message.
  5. As the operator change the first organization to a small project limit and see the Plan page.
  6. Create projects up to the limit and see the refusal message.
  7. Suspend an organization and see the read-only banner, that reads still work, and that writes are refused.
  8. Move it back to Active and see it writable.
  9. Close new organizations and see a normal user refused while the operator can still create one.
  10. Lower the AI ceiling by changing a plan and see the usage page follow.
  11. Open the platform audit and the customer's audit log and see the plan change in both, without any note.
  Add the new audit actions to the Records step. No step marked passed.
- `docs/status.md`: Phase 10 built, test counts from the final full run, `V14` not applied, subscription payments not built, known gaps (no payments or upgrade screen, no emails, operators added by SQL, no ownership transfer, no private deployment automation).

- [ ] **Step 1:** Run the full suites: `cd backend && rm -rf target/surefire-reports && ./mvnw -q verify`, `cd frontend && npm test -- --run && npm run lint && npm run build`. Expected: all pass. Record the counts.
- [ ] **Step 2:** Write the browser Part and the status update with those counts; renumber Records and the smoke test and fix the one reference in `go-live.md`.
- [ ] **Step 3:** Run `git fetch origin` then `git diff origin/main --stat`, and grep that diff for keys, `.env`, `docs/product/`, `rzp_` and personal email. Expected: none.
- [ ] **Step 4:** Commit `docs: add Phase 10 records`.
