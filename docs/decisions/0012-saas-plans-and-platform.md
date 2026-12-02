# ADR 0012: SaaS Plans, Limits and the Platform Console

Status: Accepted for dummy data only
Date: 2026-12-02
Builds on: ADR 0001 to ADR 0011, `docs/superpowers/specs/2026-12-02-phase-10-saas-plans-design.md`

## Context

Project Brain was used by one organization. To offer it as a subscription platform it needs plans, limits, a trial, onboarding for new customers, and a way for the platform owner to manage all of that without seeing any customer's project data. Taking subscription payments waits until payment keys and a first customer exist.

## Decision

**Plans and subscriptions are data**

- A `plans` table holds `INTERNAL`, `STARTER`, `TEAM`, `BUSINESS` and `ENTERPRISE` with every limit as a nullable column (empty means unlimited) and display prices. Nothing about a plan is in code. A new `plans` module owns it.
- Each organization has an `organization_subscriptions` row: plan, status (`TRIAL`, `ACTIVE`, `SUSPENDED`, `CANCELLED`), trial end, per-organization overrides and a note. In the overrides, a key that is present wins over the plan and `null` means unlimited. A trial past its end date is reported as `TRIAL_ENDED` when read; nothing has to run on a schedule.

**No row means unlimited and writable**

- An organization with no subscription row is treated as `INTERNAL`: no limits, writable. Organizations that existed before Phase 10 were given an `INTERNAL`, `ACTIVE` row by the migration. The rule also keeps every test that seeds an organization with plain SQL working, and means a bug in creating a row can never lock the developer's own organization.
- Organizations created through the API always get a `STARTER` trial row, from an `OrganizationInitializer`.

**Limits are checked where work happens**

- `PlanLimits.require` and `requireStorage` are called inside the same transaction as the write, after locking the subscription row (`SELECT … FOR UPDATE`), so two requests for the last slot cannot both pass. Members (including pending invites), projects (un-archiving counts), integrations (Jira plus each linked repository; re-connecting Jira or re-linking the same project is not a new one), agent runs per month (India calendar month, QA runs included), coding runs at once, and storage.
- Rejected: database triggers (the message and the code would live in SQL, and a trigger cannot take a plan from a table without one more join on every insert), and a URL filter (it cannot see MCP, agents, workers or retries). Because the check sits in the services, MCP and agents cannot go around it.
- Counting reads the owning modules' tables directly as read-only SQL inside `plans`. A ruling: an `api` per module just for counting would be six interfaces for no gain.

**Read-only organizations**

- A suspended or cancelled organization, or an ended trial, is read-only. `OrgTx.inOrgAs` refuses every permission except `VIEW` with `403` `ORGANIZATION_READ_ONLY`. A method that writes while holding only `VIEW` (recording a knowledge answer, story and architecture decisions, scope versions, answering a clarification) calls `OrganizationAccess.requireWritable` itself. MCP write tools check explicitly. Personal access tokens can still be created and revoked, because a token carries no business data and revoking is a safety action.
- Exceptions: a run already queued or running finishes and records its spend (that path uses `withOrgContext`, which is not refused), and a payment that already happened is still recorded (`record_gateway_payment` is unchanged).
- Portal: a client's decision or payment order is refused with a portal message that names the organization. The check is made in Spring before the existing `SECURITY DEFINER` function runs, through a small function `brain.portal_read_only_org()`, so the V11 and V12 functions are not rewritten. Reading in the portal still works.

**AI budget**

- The effective budget is the smaller of the saved setting and the plan's ceiling, worked out whenever it is read, in dollars and in tokens. The saved setting is never rewritten, so raising the plan brings it back. Saving a budget above the ceiling is refused with `422`.

**Onboarding**

- A signed-in person can create an organization unless the platform setting `organizations_open` is off. A person may create one trial organization (a setting, default 1); an ended trial still counts, and an organization the operator moved off `TRIAL` does not. Operators are exempt from both. The check runs before the organization is created.

**The platform operator**

- Operators are rows in `platform_operators`, which has no grant to the app role. There is no way to become one from inside the app; the developer adds a row with SQL.
- Console requests run through `PlatformTx`, which sets only the signed-in user and never an organization. A non-operator gets `404`, so the console's existence is not advertised. Every console `SECURITY DEFINER` function checks the operator again inside the database. They run as `brain_migrator`, which has no `BYPASSRLS`, so the migration adds read-only operator policies on the tables they count.
- Every use is written to `platform_audit_events` (opening the organization list included), without the note. A plan change is also inserted into the customer's own audit log as `PLAN_CHANGED` with source `PLATFORM`, without the note.
- The console returns names, plans and counts only. A test lists the exact columns the organization list returns, so project data cannot slip in.

## Consequences

- Subscription payments are not built: no gateway, no self-service plan change, no renewal. The operator moves organizations between plans by hand. The display prices are only display.
- Operators cannot be added from the app, and the Owner role cannot be moved to someone else.
- A plan change that lowers a limit below current usage removes nothing; it only blocks the next addition.
- Coding runs are counted when their worker ticket exists, so two coding runs started at the same instant could both pass the concurrent limit by one; agent runs, members, projects and integrations are locked.

## Alternatives rejected

- A default plan in code: a hardcoded price or limit, and a second place to change it.
- Deleting data when a trial ends: a mistake could not be undone and customers would lose trust.
- Giving the operator a read view of project data to help with support: it would break the promise that the platform owner never sees a customer's work.
