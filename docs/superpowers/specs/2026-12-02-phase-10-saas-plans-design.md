# Phase 10: Plans, Limits, Tenant Onboarding and the Platform Console Design

Status: Draft, waiting for the developer's approval
Date: 2026-12-02
Builds on: ADR 0001 to ADR 0011, `docs/deployment/go-live.md`
Roadmap line: "SaaS and private deployment: Subscriptions, tenant onboarding, deployment". PRD addendum sections 3.4, 4, 7 and the Phase 10 notes in `docs/product/roadmap-notes.md`.

## 1. Intent

Project Brain is used today by one organization, the developer's own. The PRD plans to offer it as a subscription platform where a customer company signs up, becomes the Owner of its own organization, and works inside plan limits, without the platform operator ever seeing its project data. Today any signed-in person can create any number of organizations, nothing limits what an organization uses except the AI budget, and there is no platform operator.

The developer decided on 2026-12-02 to build the **building blocks now and subscription payments later**: plans, limits, trial and onboarding, an operator console, and a private deployment guide. Taking money for subscriptions (Razorpay, invoices for subscribers, self-service plan changes) is deferred until keys exist and a first customer is near.

## 2. Goals

1. **Plans as data.** Plans (`INTERNAL`, `STARTER`, `TEAM`, `BUSINESS`, `ENTERPRISE`) live in a table with configurable limits and display prices. Nothing about a plan is hardcoded.
2. **Every organization has a subscription:** a plan, a status (`TRIAL`, `ACTIVE`, `SUSPENDED`, `CANCELLED`) and, for a trial, an end date. Existing organizations become `INTERNAL` and `ACTIVE`.
3. **Self-service onboarding.** A signed-in person can create an organization. It starts on the `STARTER` plan as a `TRIAL` of 14 days (adjustable). One trial organization per person (adjustable). The platform operator can switch new organization creation off for everyone else (invite-only mode).
4. **Limits are enforced where work happens:** members (including pending invites), projects, agent runs per month, storage, integrations, and coding runs at the same time. The AI budget gets its ceiling from the plan. A limit is a hard stop with a clear message. Background work, agents, workers and MCP cannot go around a limit.
5. **A trial that ends, or a suspended or cancelled organization, becomes read-only.** People can still sign in and see their data. Nothing can be added or changed. Nothing is deleted.
6. **Plan and usage for the customer.** Every member sees the organization's plan, status, trial end and a banner when the trial is ending or the organization is read-only. Owner and Admin see each limit with current usage.
7. **A platform console for the operator only.** The operator sees every organization with its plan, status and usage numbers, changes plan, status, trial end, limit overrides and a note, edits plans and the three platform settings, and reads the platform audit log. The console never shows project data. Every use of it is audited, and a plan change also appears in the customer's own audit log.
8. **Private deployment guide.** A documented procedure to run a separate instance for one customer.
9. Phases 1 to 9 keep working unchanged for the developer's organization.

## 3. Non-goals

- Taking subscription payments: Razorpay or any gateway, subscription invoices, payment history, renewal, billing intervals in action, proration, upgrade and downgrade by the customer. The plan table keeps display prices only. Moving an organization between plans is done by the operator.
- A customer-facing "buy" or "upgrade" screen, and emails of any kind (trial ending, limit reached). There is no email yet.
- Provisioning or automating a private instance (scripts, Terraform, Kubernetes). Part 8 is documentation and a checklist.
- Per-organization databases or storage in the cloud product. Isolation stays row-level (ADR 0001).
- Single sign-on, custom domains, white-labelling.
- Usage-based billing or overage charges.
- Adding more operators from the app. Operators are added by the developer in the database.
- Deleting an organization or its data. A cancelled organization stays, read-only.
- Moving an organization's Owner role to someone else.

## 4. Anti-goals

These would make Phase 10 a failure even if it works:

- The operator console, or any operator function, returning project data: tasks, documents, stories, knowledge, code, clients, invoices, member names beyond the Owner's contact details.
- A limit that can be bypassed: through MCP, an agent run, a coding worker, a retry, two requests at once, or by creating the project first and the member second.
- A read-only organization that can still change data through any path.
- One person creating organizations without limit to get unlimited trials.
- Breaking or limiting the developer's own organization.
- Anyone becoming a platform operator from inside the app, including through an organization role.
- A plan change that nobody can see in the customer's audit log.

## 5. Constraints

- 8 GB M1 laptop, dummy data only, public repository, no keys or personal email.
- Spring makes all data, permission and limit decisions; both the app and the database guard data (ADR 0001).
- Migrations up to `V13` are applied to Supabase. Phase 10 adds `V14` and must not edit earlier migrations. Anything added to Supabase is tried on a throwaway project first (`docs/deployment/go-live.md`).
- Modules talk only through their `api` packages (ArchUnit).
- Existing organization tables keep their security rule (`organization_id = brain.current_org_id()`). The console reads across organizations only through narrow `SECURITY DEFINER` functions, the pattern ADR 0009 used for the client portal.
- Months and counting periods use `Asia/Kolkata`, as in part C.

## 6. Approaches

Three ways to enforce limits were considered. The developer chose **1**.

- **1. A `plans` module with a check at each point of use (chosen).** Other modules call one small `plans.api` interface before acting (the same shape as `SpendGuard`). About seven one-line calls at members, projects, agent runs, uploads, GitHub and Jira, and coding runs. Counts come from the real tables, so they are always right. A separate `platform` module holds the console, the operator check and the platform audit log.
- **2. Database triggers that refuse the insert.** Cannot be bypassed, but error messages are poor, rules split between SQL and Java, and it goes against "Spring makes the decisions". Rejected.
- **3. One filter by web address.** Background workers, agent runs and MCP would slip past it. Rejected.

## 7. Design

### 7.1 Modules

- **`plans`** (new): plans, organization subscriptions, usage counting, limit checks, trial expiry, the read-only rule, and the customer's plan and usage view. Its `api` offers `PlanLimits` (limit checks, called by other modules) and `OrganizationAccess` (is this organization writable).
- **`platform`** (new): operator identity, platform settings, the console functions, and the platform audit log. It reads and changes plans and subscriptions through `plans.api`, and reaches across organizations only through the `SECURITY DEFINER` functions below.
- Existing modules gain single calls to `PlanLimits` where work starts (7.5). `organization` calls a creation check and the subscription initializer when an organization is created (it already runs `OrganizationInitializer` hooks).

### 7.2 Plans

`plans` rows (data, editable by the operator): key, name, active, display price per month and per year (rupees, optional), and these limits, each **empty meaning unlimited**:

| Limit | Meaning |
|---|---|
| members | Members plus pending invites |
| projects | Active projects (archived ones do not count) |
| aiMonthlyUsd, aiMonthlyTokens | Ceiling for the organization's AI budget |
| agentRunsPerMonth | Agent runs and coding runs started this calendar month |
| storageMb | Total size of uploaded requirement documents |
| integrations | Jira connection (0 or 1) plus projects linked to a GitHub repository |
| concurrentCodingRuns | Coding runs that are queued or running |

Starting values (my proposal, change them in the console):

| Plan | Members | Projects | AI per month | Agent runs | Storage | Integrations | Coding runs at once |
|---|---|---|---|---|---|---|---|
| `INTERNAL` | unlimited | unlimited | unlimited | unlimited | unlimited | unlimited | unlimited |
| `STARTER` (price ₹999) | 3 | 3 | $5 and 2M tokens | 50 | 500 MB | 1 | 1 |
| `TEAM` (₹4,999) | 10 | 15 | $25 and 10M tokens | 500 | 5,000 MB | 3 | 2 |
| `BUSINESS` (₹19,999) | 50 | unlimited | $100 and 50M tokens | 5,000 | 50,000 MB | 10 | 5 |
| `ENTERPRISE` (custom) | unlimited by default | | | | | | |

Per-organization **overrides** replace any single limit for one organization (the way `ENTERPRISE` customers get custom numbers). An override of "unlimited" is allowed.

### 7.3 Subscriptions and status

One row per organization: plan key, status, `trial_ends_at`, an optional `current_period_ends_at` (kept for the later payments work and unused now), overrides, an operator note (up to 500 characters), `updated_by`, `updated_at`, `version`.

- **Created** when an organization is created, **by anyone including an operator**: plan `STARTER`, status `TRIAL`, `trial_ends_at` = now plus the trial days setting. The operator moves an organization they set up to `ACTIVE` by hand. *(Claude's call.)* The migration gives every existing organization `INTERNAL` and `ACTIVE`.
- **Effective status** is worked out when read, with no scheduled job: a `TRIAL` whose end date has passed is **trial ended**, treated like `SUSPENDED`. The operator moves an organization to `ACTIVE`, or extends the trial, by hand.
- `ACTIVE` and an unexpired `TRIAL` are writable. `SUSPENDED`, `CANCELLED` and trial ended are **read-only**.

### 7.4 The read-only rule

On a read-only organization every write is refused with `403`, code `ORGANIZATION_READ_ONLY`, "This organization's plan is not active. You can view your data but not change it. Ask the platform owner." This covers the team API, MCP tools, agent and coding run starts, and any other write path; a run already in progress is allowed to finish. **Where it is checked** *(Claude's call, following the builder check)*: `OrgTx.inOrg` refuses any permission other than `VIEW` on a read-only organization. Every method that writes while holding only `VIEW` (the builder lists them by reading the code, and a test covers each), every MCP tool that writes, every agent and coding run start, and every worker entry point calls `OrganizationAccess` explicitly. Organization creation itself is exempt. There is **no allow-list of writes** on a read-only organization (the Owner cannot even lower the AI budget), with two exceptions that are not "work": a payment that already happened is still recorded (a gateway payment, because the money moved), and runs already queued or running finish. The builder must prove every write path is covered (section 8).

**The client portal** *(Claude's call, which the developer should check)*: client decisions and payment orders in the portal are writes too, so on a read-only organization they are refused with the same message, shown to the client as "This account is read-only right now. Please contact <the organization>." The portal's `SECURITY DEFINER` functions check the subscription inside the database. The cost if this is wrong: while a customer's plan is lapsed, that customer's own clients cannot approve or pay. It never applies to the developer's own `INTERNAL` organization. Reading, signing in, and the customer's own plan view keep working. The operator is not exempt inside an organization: the console, not the organization's own screens, is how they act.

### 7.5 Limits: where and how

A check refuses with `409`, code `PLAN_LIMIT_REACHED`, and a detail such as "Your plan allows 3 projects. Ask the platform owner to change your plan.", plus the limit and the current usage in the response. Checks run inside the same transaction that does the work, taking a lock on the organization's subscription row, so two requests at once cannot both pass.

| Limit | Checked when |
|---|---|
| members | An invite is created (members plus pending invites). Accepting an invite is not checked again, because it was counted when created. A plan change that puts an organization over a limit never removes anything; it only stops new additions. |
| projects | A project is created, and an archived project is made active again |
| agentRunsPerMonth | A user starts an agent run or a coding run. It counts rows in the existing run tables for the calendar month, so a retry (a new run row) counts again, and a run that is already queued is not counted again when a worker picks it up. |
| storageMb | A requirement document is uploaded |
| integrations | Jira is connected, or a project is linked to a GitHub repository. Unlinking or disconnecting frees the slot; linking again is checked again. |
| concurrentCodingRuns | A coding run is started |
| AI budget | The existing `SpendGuard` stays. The effective budget is **worked out when read** as the lower of the Owner's saved setting and the plan ceiling (through `plans.api`); the saved setting is never rewritten, so a plan change takes effect at once and reverses cleanly. The Owner cannot save a budget above the ceiling. |

The existing usage page keeps its numbers. Existing organizations on `INTERNAL` are not limited, so their behaviour does not change.

### 7.6 Onboarding

- `POST /organizations` first runs the creation check: if the platform setting **new organizations open** is off, only operators may create one (`403`, code `ORGANIZATIONS_CLOSED`, "New organizations are not open right now."). Otherwise a person who already **created** (`created_by`) the allowed number of trial organizations (counting those still on `TRIAL` or whose trial ended; transferring ownership is a non-goal) is refused (`409`, code `TRIAL_LIMIT`, "You already have a trial organization."). Operators are exempt from both.
- Counting a person's organizations crosses organizations, so it goes through a narrow `SECURITY DEFINER` function.
- Supabase sign-up (separate from this) must be on for people to reach this; the go-live guide turns it off by default. The private deployment guide and the ADR say so.
- The creator becomes Owner, as today. Nothing else about onboarding changes.

### 7.7 The platform operator and console

- **Operators** are rows in `platform_operators` (user id, added date, note). The table has **no grant to `brain_app`**; only the `SECURITY DEFINER` functions read it. The developer adds an operator with one SQL statement in Supabase (documented). There is no screen or API to add one.
- **`PlatformTx`**, like `PortalTx`, runs a console request in one transaction that sets the signed-in user and never the organization. Every console function checks, inside the database, that the signed-in user is an operator, and Spring checks it again. A non-operator gets `404` (not `403`, so the console's existence is not advertised).
- **Console functions** (all `SECURITY DEFINER`, running as `brain_migrator`, which has no `BYPASSRLS`; `V14` therefore adds read-only `brain_migrator` policies on each table whose rows are counted, as `V11` did for the portal, and every new organization-scoped table has `FORCE ROW LEVEL SECURITY`. Each function writes a platform audit event in the same transaction):
  - list organizations: id, name, slug, created date, the display name and email of each user who holds the `OWNER` role (there may be several), plan, status, trial end, and usage counts and numbers (members, projects, agent runs this month, storage, AI cost this month);
  - change an organization's plan, status, trial end, overrides and note (version-checked). This also inserts `PLAN_CHANGED` into **that organization's** audit log directly from the function, in the same transaction (the portal audit function of `V11` is the pattern), with source `PLATFORM` and the plan keys and status, never the note;
  - list and edit plans (limits, display prices, active);
  - read and edit the platform settings;
  - list the platform audit log.
- **Platform settings** (one row): `organizations_open` (default true), `trial_days` (default 14), `max_trial_orgs_per_user` (default 1).
- **Platform audit** (`platform_audit_events`): actor, action, target organization (optional), metadata (plan keys, status, setting names and values; never the note or customer data), time. Readable only through the console function. Opening the organization list is itself audited.
- The console never returns any table that holds project data. A test lists every column the functions return.

### 7.8 Screens

- **Everyone in an organization:** a banner under the header when the trial ends within 7 days ("Trial ends in N days") or the organization is read-only. Limit and read-only messages show inline where the action was refused.
- **Plan and usage** (Owner and Admin, under **Team** or **Usage**): plan name, status, trial end, and each limit with usage and a bar; "unlimited" shown as such.
- **Platform console** (`/platform`, link shown only to operators): **Organizations** (table with usage, filters by status and plan, a detail panel to change plan, status, trial end, overrides and note), **Plans** (edit limits and prices), **Settings** (the three settings), **Audit** (list).

### 7.9 Private deployment (documentation)

`docs/deployment/private-deployment.md` and an ADR. It covers a separate instance for one customer: a dedicated Supabase project and storage, their own domain and environment variables (including their AI provider keys), the one-time role bootstrap, the first Owner (open organization creation, create the Owner, then close it), the instance running with every organization on `INTERNAL` or a plan the customer's operator sets, how an upgrade is done (staging first, migrations applied by the backend, backup before), backup and restore, and what is **not** automated. It builds on `docs/deployment/go-live.md` and does not repeat it.

### 7.10 Records

`V14__plans_and_platform.sql`, all with RLS forced where organization-scoped, following the existing patterns:

- `plans` (not organization-scoped; read-only for `brain_app` except through functions), seeded with the five plans.
- `organization_subscriptions` (organization-scoped), a row for every existing organization (`INTERNAL`, `ACTIVE`).
- `platform_operators`, `platform_settings`, `platform_audit_events`: no grants to `brain_app`; functions only.
- The `SECURITY DEFINER` functions and `brain_migrator` policies of 7.6 and 7.7, including the cross-organization usage counts and the trial count.
- Audit actions: `PLAN_CHANGED` (in the organization's log), and platform audit actions `PLATFORM_ORGANIZATIONS_VIEWED`, `PLATFORM_SUBSCRIPTION_CHANGED`, `PLATFORM_PLAN_CHANGED`, `PLATFORM_SETTINGS_CHANGED`.
- ADR `0012-saas-plans-and-platform.md` and ADR `0013-private-deployment.md`.

## 8. Testing

- **Spring:**
  - plans and subscriptions: creation starts a trial with the right end date; existing organizations are `INTERNAL`; effective status after the trial date; overrides replace a limit; empty means unlimited.
  - each limit (members including pending invites, projects and un-archiving, agent runs, storage, integrations, concurrent coding runs, AI ceiling): refused at the exact boundary with the exact message and numbers; allowed just below; two requests at once cannot both pass; `INTERNAL` is never refused; MCP and a worker path cannot bypass a limit.
  - read-only: every kind of write (team API, MCP tool, agent start, coding run start, upload, invite) is refused on a suspended, cancelled and trial-ended organization; reads still work; a run in progress finishes.
  - onboarding: creation closed refuses non-operators and allows operators; the trial limit refuses the second trial and counts an ended trial; operators are exempt.
  - console: a non-operator gets `404` on every console route; the database function also refuses a non-operator; an operator changes plan, status, trial and overrides with a version check; each action writes a platform audit event; a plan change writes `PLAN_CHANGED` into the organization's log without the note; the console functions return no project data (list the returned columns); an organization member and a portal client cannot read the new platform tables.
  - the AI budget: effective budget is the lower of the Owner's setting and the plan ceiling, and a higher save is refused.
  - RLS on `organization_subscriptions`; ArchUnit module rules.
- **Frontend:** the banner (trial ending, read-only), the plan and usage page, inline limit and read-only messages, the console screens and their operator-only link, and the console's `404` handling for a non-operator.
- **Browser:** a new Part in `docs/testing/browser-acceptance.md` (Records and the smoke test move down), not marked passed until the developer runs it.

## 9. Left to the builder

- Exact API paths, field names, page layout and list limits.
- Where the central read-only check lives, and how the per-limit checks lock the subscription row.
- The exact shape of the `PlanLimits` and `OrganizationAccess` interfaces, and of the cross-organization functions.
- How usage counts are queried so the console list needs a fixed number of queries.
- Dummy seed data for manual testing, and the exact SQL statement documented for adding an operator.
