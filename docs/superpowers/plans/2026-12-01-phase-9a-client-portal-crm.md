# Phase 9 Part A: CRM and Client Portal Implementation Plan

> **For agentic workers:** REQUIRED SUB-SKILL: Use superpowers:subagent-driven-development (recommended) or superpowers:executing-plans to implement this plan task-by-task. Steps use checkbox (`- [ ]`) syntax for tracking.

**Goal:** Owners and Admins keep leads, clients, contacts, opportunities and follow-ups; client contacts sign in to a portal that shows only their client's projects, where they approve frozen scope versions and accept signed-off releases.

**Architecture:** Two new Spring modules. `crm` owns leads, clients, contacts, opportunities, follow-ups and client-to-project links. `portal` owns portal invites, client users, scope versions, release acceptances and `PortalTx`. `PortalTx` sets `app.current_user_id` and `app.current_client_id` but never `app.current_org_id`, so every internal table shows no rows to a portal request. The portal reads only its own tables (by a `client_id` read policy) and one `SECURITY DEFINER` project summary function; client decisions and portal audit go through narrow `SECURITY DEFINER` functions.

**Tech Stack:** Java 17, Spring Boot 4.2, JdbcClient, Flyway, Testcontainers, PostgreSQL RLS; React, TypeScript, TanStack Query, Tailwind, Vitest.

**Spec:** `docs/superpowers/specs/2026-12-01-phase-9a-client-portal-crm-design.md`

## Global Constraints

- Work in worktree `.claude/worktrees/phase-9a-client-portal-crm-28f4da` on branch `claude/phase-9a-client-portal-crm-28f4da`. Stop for developer review before every commit. Never read, print or commit `.env`. Never copy or commit `docs/product/`. Do not push.
- Dummy data only. Tests never call Supabase, GitHub, Jira or a model.
- Schema changes go only in `V11__crm_client_portal.sql`, written to apply on top of `V10` in one go. Do not edit earlier migrations. Do not apply anything to Supabase.
- New modules `com.projectbrain.crm` and `com.projectbrain.portal`. Add `"crm"` and `"portal"` to `ArchitectureTest.MODULES`. Cross-module calls only through `api` packages.
- New permission `MANAGE_CRM`, given to `OWNER` (all permissions) and `ADMIN` in `Role.java` and in `frontend/src/features/organizations/useOrganizations.ts`.
- `PortalTx` never sets `app.current_org_id`. No portal code may use `OrgTx`, and no team code may use `PortalTx`.
- Portal routes live under `/api/v1/portal/...`; team routes under `/api/v1/organizations/{orgId}/...`. Any portal refusal for a client, project, scope version or release the user cannot see is `404` "Not found.", the same for every case.
- Lead status `NEW`, `CONTACTED`, `QUALIFIED`, `WON`, `LOST`. Client status `ACTIVE`, `ARCHIVED`. Opportunity stage `OPEN`, `WON`, `LOST`. Follow-up kind `CALL`, `EMAIL`, `MEETING`, `NOTE`. Scope version status `SENT`, `APPROVED`, `CHANGES_REQUESTED`, `WITHDRAWN`. Release acceptance status `PENDING`, `ACCEPTED`, `PROBLEM_REPORTED`.
- Limits: company, client, contact and opportunity names 1–200 characters; email 3–320; phone ≤40; job title ≤100; lead source ≤100; lost reason 1–500; notes ≤10,000; follow-up summary 1–4,000; decision comments 1–4,000; scope summary 1–10,000; 1–200 stories per scope version; estimated value `numeric(14,2)` ≥ 0; currency three capital letters, default `INR`.
- Messages (exact): lost without reason `422` "Give a reason for losing this lead."; converting a won lead `409` "This lead is already a client."; duplicate client name `409` code `CLIENT_NAME_TAKEN` "A client with this name already exists."; project linked elsewhere `409` "This project already belongs to client <name>."; invite without email `422` "Add an email address to invite this contact."; scope or release on an unlinked project `409` "Link this project to a client first."; no Project Manager role `409` "Add a Project Manager job role to the organization first."; no stories `422` "Choose at least one approved story."; changes without comment `422` "Say what needs to change."; stale scope decision `409` "This scope changed. Reload to see the latest version."; release not signed off `409` "Sign off this release first."; release sent twice `409` "This release was already sent to the client."; problem without comment `422` "Describe the problem."; release already decided `409` "This release was already decided."
- Scope sender: `ProjectTeamLookup.approvers(orgId, projectId, <id of the active job role named "Project Manager">, null, true)`. Sending is not approving, so the self rule does not apply.
- Audit actions add: `LEAD_CREATED`, `LEAD_UPDATED`, `LEAD_CONVERTED`, `CLIENT_CREATED`, `CLIENT_UPDATED`, `CLIENT_ARCHIVED`, `CLIENT_RESTORED`, `CONTACT_CREATED`, `CONTACT_UPDATED`, `CONTACT_DELETED`, `OPPORTUNITY_CREATED`, `OPPORTUNITY_UPDATED`, `FOLLOW_UP_LOGGED`, `CLIENT_PROJECT_LINKED`, `CLIENT_PROJECT_UNLINKED`, `PORTAL_INVITE_CREATED`, `PORTAL_INVITE_CANCELLED`, `PORTAL_INVITE_ACCEPTED`, `PORTAL_ACCESS_REVOKED`, `SCOPE_VERSION_SENT`, `SCOPE_VERSION_WITHDRAWN`, `SCOPE_APPROVED`, `SCOPE_CHANGES_REQUESTED`, `RELEASE_SENT_TO_CLIENT`, `RELEASE_ACCEPTED`, `RELEASE_PROBLEM_REPORTED`. Portal actions carry metadata `{"source": "PORTAL"}`. Metadata never holds emails, phone numbers, notes, summaries, comments or tokens.
- Every new route goes into `docs/api/openapi.yaml` in the task that adds it.
- Browser checks go into a new Part of `docs/testing/browser-acceptance.md`, placed before "Records". Never mark a step done.
- Plan choice for something the spec left open: portal decisions use `SECURITY DEFINER` functions, so portal policies are read-only.

## Review Focus

1. A person who is a team member of organization X and a client user of a client in organization Y calls a portal route with a client id from X they are not a contact of: `404`; their team routes in X still work. (Task 5.)
2. A project is unlinked from its client after a scope version was sent: the portal no longer lists it, the contact's decision returns `404`, and the team still sees the version history. (Tasks 5 and 6.)
3. Two contacts of the same client decide the same scope version at the same moment: one decision saves, the other gets `409` "This scope changed. Reload to see the latest version." (Task 6.)
4. A contact's email is changed after their invite was created: pending invites for that contact are cancelled, so the old link returns `404`. (Task 4.)
5. A client is archived while a contact has the portal open: the next portal request returns `404`; restoring the client brings the same access back without a new invite. (Tasks 3 and 5.)

---

### Task 1: V11 schema and permission

**Files:**
- Create: `backend/src/main/resources/db/migration/V11__crm_client_portal.sql`, `backend/src/test/java/com/projectbrain/CrmPortalSchemaTest.java`
- Modify: `backend/src/main/java/com/projectbrain/organization/api/Permission.java`, `organization/api/Role.java`, `backend/src/test/java/com/projectbrain/ArchitectureTest.java`, `frontend/src/features/organizations/useOrganizations.ts`

**Interfaces:**
- Follow V9 and V10 for composite `(organization_id, id)` keys, `ENABLE` and `FORCE` RLS, the standard `organization_id = brain.current_org_id()` policy, grants to `brain_app`, `version bigint` on editable rows.
- `leads(id, organization_id, company_name, contact_name, email, phone, source, status, lost_reason, owner_user_id, notes, client_id, created_by, created_at, updated_at, version)`. Checks: `status = 'LOST'` ⇔ `lost_reason IS NOT NULL`; `status = 'WON'` ⇔ `client_id IS NOT NULL`.
- `clients(id, organization_id, name, status, notes, lead_id, created_by, created_at, updated_at, version)`. Unique `(organization_id, lower(name))`.
- `contacts(id, organization_id, client_id, name, email, phone, job_title, created_at, updated_at, version)`.
- `opportunities(id, organization_id, lead_id, client_id, title, estimated_value numeric(14,2), currency, stage, expected_close_date date, project_id, created_by, created_at, updated_at, version)`. Check exactly one of `lead_id`, `client_id`; `project_id` only when `client_id` is set.
- `follow_ups(id, organization_id, lead_id, client_id, opportunity_id, kind, summary, happened_at, next_follow_up_on date, created_by, created_at)`. Exactly one of `lead_id`, `client_id`. `brain_app` gets `SELECT, INSERT` plus `UPDATE (lead_id, client_id)` only, so convert can move entries and nothing else changes.
- `client_projects(organization_id, client_id, project_id, linked_by, linked_at)`, PK `(organization_id, project_id)`.
- `client_portal_invites(id, organization_id, client_id, contact_id, email, token_hash, created_by, expires_at, accepted_by, accepted_at, cancelled_by, cancelled_at, created_at)` with the same pair and outcome checks and pending-email partial unique index as `organization_invites`.
- `client_users(organization_id, client_id, contact_id, user_id, created_at)`, PK `(organization_id, contact_id)`, unique `(client_id, user_id)`, FK to contacts `ON DELETE CASCADE`.
- `scope_versions(id, organization_id, client_id, project_id, number int, summary, stories jsonb, status, sent_by, sent_at, decided_by, decided_by_name, decided_at, decision_comment, version)`. Unique `(organization_id, project_id, number)`; partial unique one `SENT` per project. `stories` is an array of `{id, title, asA, iWant, soThat, acceptanceCriteria, priority}`.
- `release_acceptances(id, organization_id, client_id, project_id, release_id, release_name, release_notes, signed_off_at, status, sent_by, sent_at, decided_by, decided_by_name, decided_at, decision_comment, version)`. Unique `(organization_id, release_id)`. `decided_by_name` is the deciding contact's name copied at decision time, so history reads well after the contact is removed.
- Functions, all `SET search_path = ''`, granted only to `brain_app`:
  - `brain.current_client_id() RETURNS uuid` reading `app.current_client_id`, like `current_org_id()`.
  - `brain.portal_client_org(p_client uuid) RETURNS uuid`, `SECURITY DEFINER`: the client's organization id when `current_user_id()` is a client user of it and the client is `ACTIVE`, else null.
  - `brain.my_portal_clients() RETURNS TABLE(client_id uuid, client_name text, organization_name text)`, `SECURITY DEFINER`: active clients the current user is a client user of.
  - `brain.accept_portal_invite(p_hash text) RETURNS uuid`, `SECURITY DEFINER`: checks pending, not expired, current user's profile email equals the invite email ignoring case, contact still exists; inserts the client user (no-op if present), marks accepted, writes `PORTAL_INVITE_ACCEPTED`; returns client id or null.
  - `brain.portal_projects() RETURNS TABLE(project_id uuid, name text, status text, stories_total int, stories_done int)`, `SECURITY DEFINER`: for `current_client_id()` only, re-checking the current user is its client user and the client is active. Progress as in spec 7.5: stories of the latest `APPROVED` scope version by stored id, else the project's `APPROVED` and `CONVERTED` stories; done when `story_drafts.task_id` points to a `DONE` task.
  - `brain.portal_decide_scope(p_version uuid, p_number int, p_approve boolean, p_comment text) RETURNS text` and `brain.portal_decide_release(p_acceptance uuid, p_accept boolean, p_comment text) RETURNS text`, `SECURITY DEFINER`: lock the row, re-check client user and active client and that the project is still linked to the client, write the decision and the audit event as the current user with `{"source":"PORTAL"}`. Return `OK`, `NOT_FOUND`, `STALE` (scope not `SENT` or number differs) or `DECIDED` (release not `PENDING`).
- Portal read policies, `FOR SELECT`: `client_users` where `client_id = current_client_id() AND user_id = current_user_id()`; `scope_versions` and `release_acceptances` where `client_id = current_client_id()` and the project is in `client_projects` for that client (checked through a `SECURITY DEFINER` helper, because `client_projects` has only the organization policy).

- [ ] **Step 1:** Write failing `CrmPortalSchemaTest`: RLS hides other organizations' rows in every new table; with only `app.current_client_id` and `app.current_user_id` set, `tasks`, `projects`, `releases`, `story_drafts`, `leads`, `clients` and `contacts` return zero rows; a client user reads its own client's scope versions and not another client's; a second `SENT` version per project is refused; a project cannot link to two clients; a `LOST` lead without reason is refused; `brain_app` cannot update `follow_ups.summary` or delete follow-ups; `portal_projects()` counts a converted story with a `DONE` task as done and one with a deleted task as not done; `portal_client_org` returns null for an archived client. Add `"crm"` and `"portal"` to `ArchitectureTest.MODULES`.
- [ ] **Step 2:** Run `cd backend && ./mvnw -q test -Dtest=CrmPortalSchemaTest`. Expected: FAIL.
- [ ] **Step 3:** Write the migration; add `MANAGE_CRM` to `Permission`, `ADMIN` in `Role`, and the frontend role map.
- [ ] **Step 4:** Run `./mvnw -q verify`. Expected: all pass, including every existing test.
- [ ] **Step 5:** Stop for developer review, then commit `feat: add CRM and client portal schema`.

### Task 2: Leads, opportunities and follow-ups

**Files:**
- Create in `backend/src/main/java/com/projectbrain/crm/`: `LeadController.java`, `LeadService.java`, `LeadStore.java`, `OpportunityController.java`, `OpportunityService.java`, `FollowUpController.java`, `FollowUpService.java`, `CrmStore.java` (shared lookups)
- Test: `backend/src/test/java/com/projectbrain/LeadApiTest.java`, `OpportunityApiTest.java`, `FollowUpApiTest.java`

**Interfaces:**
- All routes `orgTx.inOrg(orgId, Permission.MANAGE_CRM, ...)`.
- `GET /leads?status=` newest first, each with its next follow-up date (latest `next_follow_up_on` among its follow-ups); `POST /leads`; `GET /leads/{leadId}` with opportunities and follow-ups (newest first); `PATCH /leads/{leadId}` with `version`, stale `409`. A plain edit may not set `WON` (`422` "Use Convert to client to win a lead.").
- `POST /opportunities` with `leadId` or `clientId`; `PATCH /opportunities/{id}`. A `projectId` must be linked to the opportunity's client (`422` "Link this project to the same client first.").
- `POST /follow-ups` with `leadId` or `clientId`, optional `opportunityId` belonging to the same lead or client. No update or delete route.

- [ ] **Step 1:** Write failing tests: Member and Viewer get `403`, non-member `404`; lead create, filter, edit, stale `409`; lost reason rule and message; `WON` refused on edit; opportunity exactly-one rule and project rule; follow-up logged and listed, next follow-up date on the leads list; audit actions recorded without email, phone, notes or summary.
- [ ] **Step 2:** Run `./mvnw -q test -Dtest='LeadApiTest,OpportunityApiTest,FollowUpApiTest'`. Expected: FAIL.
- [ ] **Step 3:** Implement following the `quality` module's controller, service and store split.
- [ ] **Step 4:** Run `./mvnw -q verify`. Expected: all pass.
- [ ] **Step 5:** Stop for developer review, then commit `feat: add leads, opportunities and follow-ups`.

### Task 3: Clients, contacts, convert and project links

**Files:**
- Create in `crm/`: `ClientController.java`, `ClientService.java`, `ClientStore.java`, `ContactController.java`, `ContactService.java`, `ConvertLeadService.java`, `crm/api/ClientDirectory.java`, `crm/ClientDirectoryImpl.java`
- Test: `ClientApiTest.java`, `ConvertLeadApiTest.java`, `ClientProjectApiTest.java`

**Interfaces:**
- Produces `crm.api.ClientDirectory` (must run inside an organization transaction):
  - `Optional<ClientRef> clientOfProject(UUID orgId, UUID projectId)`; `record ClientRef(UUID id, String name, boolean active)`.
  - `List<ContactRef> contacts(UUID orgId, UUID clientId)`; `record ContactRef(UUID id, String name, String email)`.
  - Spring event `crm.api.ContactChanged(UUID orgId, UUID contactId, boolean deleted, boolean emailChanged)`, published by `ContactService` in the same transaction. Task 4 listens for it.
- Routes (`MANAGE_CRM`): `GET/POST /clients`; `GET/PATCH /clients/{clientId}` (name, notes, status `ACTIVE`/`ARCHIVED` with `CLIENT_ARCHIVED`/`CLIENT_RESTORED`); `POST /clients/{clientId}/contacts`; `PATCH/DELETE /contacts/{contactId}`; `POST /clients/{clientId}/projects {projectId}`; `DELETE /clients/{clientId}/projects/{projectId}`.
- `POST /leads/{leadId}/convert {clientName?, existingClientId?}`: with neither, the client name is the company name. A name clash returns `CLIENT_NAME_TAKEN` so the screen offers rename or attach. Moves the lead's opportunities and follow-ups to the client, adds a contact from the lead's contact fields when a name is given, sets the lead `WON` with `client_id`. One transaction, one `LEAD_CONVERTED` audit.
- `GET /projects/{projectId}/client` with `Permission.VIEW`: `{id, name}` or `204`. Members see only this.

- [ ] **Step 1:** Write failing tests: unique name ignoring case; archive and restore audited; contact CRUD; contact delete publishes `ContactChanged(deleted=true)`, email change publishes `emailChanged=true`; convert with default name, new name, existing client, clash `409 CLIENT_NAME_TAKEN`, already won `409`; opportunities and follow-ups moved; project linked twice `409` with the client's name; unlink audited; `GET /projects/{id}/client` works for a Viewer and hides notes.
- [ ] **Step 2:** Run `./mvnw -q test -Dtest='ClientApiTest,ConvertLeadApiTest,ClientProjectApiTest'`. Expected: FAIL.
- [ ] **Step 3:** Implement.
- [ ] **Step 4:** Run `./mvnw -q verify`. Expected: all pass.
- [ ] **Step 5:** Stop for developer review, then commit `feat: add clients, contacts and lead conversion`.

### Task 4: Portal invites and access

**Files:**
- Create in `backend/src/main/java/com/projectbrain/portal/`: `PortalInviteController.java`, `PortalInviteService.java`, `PortalAccessStore.java`, `PortalContactListener.java`, `PortalMeController.java`
- Test: `PortalInviteApiTest.java`

**Interfaces:**
- Consumes `ClientDirectory`, `ContactChanged`, `organization.InviteToken` pattern (copy the token and hash approach into `portal`; do not import a non-api class).
- Team routes (`MANAGE_CRM`): `POST /contacts/{contactId}/portal-invites` returns `{inviteId, token, expiresAt}` once (cancels an existing pending invite for the contact first); `POST /portal-invites/{inviteId}/cancel`; `DELETE /contacts/{contactId}/portal-access`; `GET /clients/{clientId}/portal-access` listing each contact's state `NONE`, `INVITED`, `ACTIVE`.
- `PortalContactListener` on `ContactChanged`: deleted or email changed cancels the contact's pending invites (client user rows cascade on delete).
- Signed-in routes, no organization: `POST /api/v1/portal/invites/accept {token}` runs `orgTx.asUser`-style context (user only) and calls `brain.accept_portal_invite`; null gives `404` "Not found."; returns `{clientId}`. `GET /api/v1/portal/clients` calls `brain.my_portal_clients()`.
- Frontend link: `<app origin>/portal/invite#<token>`.

- [ ] **Step 1:** Write failing tests: invite needs an email; one link returned, only the hash stored; wrong email, expired, cancelled, used and unknown tokens all give the same `404`; accept creates access and lists the client; email change cancels the pending invite; revoke removes access and is audited; a portal user is not added to `organization_members`.
- [ ] **Step 2:** Run `./mvnw -q test -Dtest=PortalInviteApiTest`. Expected: FAIL.
- [ ] **Step 3:** Implement.
- [ ] **Step 4:** Run `./mvnw -q verify`. Expected: all pass.
- [ ] **Step 5:** Stop for developer review, then commit `feat: invite client contacts to the portal`.

### Task 5: PortalTx and portal reads

**Files:**
- Create in `portal/`: `PortalTx.java`, `PortalController.java`, `PortalReadStore.java`
- Test: `PortalIsolationTest.java`, `PortalReadApiTest.java`

**Interfaces:**
- `PortalTx.inClient(UUID clientId, Supplier<T> work)`: one transaction; sets `app.current_user_id` and `app.current_org_id = ''`; calls `brain.portal_client_org(clientId)`, null → `404` "Not found."; sets `app.current_client_id`; runs work. Package-private outside `portal`.
- `GET /api/v1/portal/clients/{clientId}/projects` from `brain.portal_projects()`.
- `GET /api/v1/portal/clients/{clientId}/projects/{projectId}`: the project summary row (absent → `404`), its scope versions (newest first, the open one marked) and release acceptances (newest first), each with `decided_by_name`.

- [ ] **Step 1:** Write failing `PortalIsolationTest`: inside `PortalTx`, raw selects on `tasks`, `projects`, `releases`, `story_drafts`, `ai_runs`, `audit_events`, `leads`, `contacts` return zero rows; client A's user gets `404` for client B's id and for B's project id under A; a team member who is not a client user gets `404`; archived client `404`, restored works again; revoked user `404`; an unlinked project disappears. Write `PortalReadApiTest` for the list and detail shapes and progress numbers.
- [ ] **Step 2:** Run `./mvnw -q test -Dtest='PortalIsolationTest,PortalReadApiTest'`. Expected: FAIL.
- [ ] **Step 3:** Implement.
- [ ] **Step 4:** Run `./mvnw -q verify`. Expected: all pass.
- [ ] **Step 5:** Stop for developer review, then commit `feat: add the portal entry point and project reads`.

### Task 6: Scope versions

**Files:**
- Create in `portal/`: `ScopeVersionController.java`, `ScopeVersionService.java`, `ScopeVersionStore.java`
- Modify: `PortalController.java` (decision route)
- Test: `ScopeVersionApiTest.java`

**Interfaces:**
- Consumes `RequirementReader.approvedStories(orgId, projectId)`, `ClientDirectory.clientOfProject`, `ProjectTeamLookup.approvers`, the job role lookup used by `TestRoundService` for "QA" (same approach for "Project Manager").
- Team: `GET /projects/{projectId}/scope-versions` (`VIEW`); `POST /projects/{projectId}/scope-versions {summary, storyIds}` sends at once: checks sender, linked active client, every id in the approved list, copies the stories, numbers next, withdraws the open version (audited `SCOPE_VERSION_WITHDRAWN`), audits `SCOPE_VERSION_SENT` with `{number, storyCount}`. Response includes `hasPortalAccess` (any active client user) for the warning. `POST /scope-versions/{id}/withdraw` (same sender rule).
- Portal: `POST /api/v1/portal/clients/{clientId}/scope-versions/{id}/decision {decision: "APPROVE"|"REQUEST_CHANGES", number, comment}` inside `PortalTx`, calling `brain.portal_decide_scope`. `NOT_FOUND` → `404`, `STALE` → `409`, missing comment for changes → `422`.

- [ ] **Step 1:** Write failing tests: Project Manager sends, Owner sends when nobody holds the role, Member without the role `403`, no Project Manager job role `409`; unlinked project `409`; unknown or unapproved story id `422`; frozen copy unchanged after the story is edited; second send withdraws the first; client approves; changes need a comment; stale number `409`; decided version cannot be decided again (`409`); a team member calling the portal route for a client they are not a contact of gets `404`; two concurrent decisions leave one saved and one `409`; audit with `source: PORTAL`.
- [ ] **Step 2:** Run `./mvnw -q test -Dtest=ScopeVersionApiTest`. Expected: FAIL.
- [ ] **Step 3:** Implement.
- [ ] **Step 4:** Run `./mvnw -q verify`. Expected: all pass.
- [ ] **Step 5:** Stop for developer review, then commit `feat: send scope versions for client approval`.

### Task 7: Release acceptance and client decisions list

**Files:**
- Create in `portal/`: `ReleaseAcceptanceController.java`, `ReleaseAcceptanceService.java`, `ClientDecisionsController.java`
- Modify: `quality/api/Releases.java` and its implementation (add a read), `PortalController.java`
- Test: `ReleaseAcceptanceApiTest.java`, `ClientDecisionsApiTest.java`

**Interfaces:**
- Adds to `quality.api.Releases`: `Optional<SignedOffRelease> signedOff(UUID orgId, UUID releaseId)`; `record SignedOffRelease(UUID id, UUID projectId, String name, String notes, Instant signedOffAt)`. Empty for a draft or unknown release.
- Team: `POST /releases/{releaseId}/client-acceptance` (`SIGN_OFF_RELEASES`): draft `409` "Sign off this release first.", unlinked `409`, twice `409`; copies name, notes and `signedOffAt`. `GET /releases/{releaseId}/client-acceptance` (`VIEW`): the acceptance or `204`.
- Portal: `POST /api/v1/portal/clients/{clientId}/release-acceptances/{id}/decision {decision: "ACCEPT"|"REPORT_PROBLEM", comment}` via `brain.portal_decide_release`; `DECIDED` → `409` "This release was already decided."
- `GET /client-decisions` (`MANAGE_CRM`): scope versions `CHANGES_REQUESTED` and acceptances `PROBLEM_REPORTED` decided in the last 30 days, newest first, each `{type, projectId, projectName, clientName, title, decidedAt}`. No comment text in the list.

- [ ] **Step 1:** Write failing tests: Admin `403` on send; draft, unlinked and repeat refused with the messages; copy matches the release; accept; problem needs a comment; second decision `409`; decisions list shows only negative decisions within 30 days and is `403` for Members.
- [ ] **Step 2:** Run `./mvnw -q test -Dtest='ReleaseAcceptanceApiTest,ClientDecisionsApiTest'`. Expected: FAIL.
- [ ] **Step 3:** Implement.
- [ ] **Step 4:** Run `./mvnw -q verify`. Expected: all pass.
- [ ] **Step 5:** Stop for developer review, then commit `feat: send releases for client acceptance`.

### Task 8: Screens: CRM

**Files:**
- Create in `frontend/src/features/crm/`: `useCrm.ts`, `LeadsPage.tsx`, `LeadDetail.tsx`, `ConvertLeadDialog.tsx`, `ClientsPage.tsx`, `ClientDetail.tsx`, `ContactList.tsx`, `PortalAccessPanel.tsx`, `OpportunityList.tsx`, `FollowUpLog.tsx`, `Leads.test.tsx`, `Clients.test.tsx`
- Modify: `AppRoutes.tsx` (`crm/leads`, `crm/leads/:leadId`, `crm/clients`, `crm/clients/:clientId`), `components/AppLayout.tsx` (CRM link when `MANAGE_CRM`), `frontend/src/api/schema.d.ts` (regenerate from OpenAPI as earlier phases did)

**Interfaces:**
- Leads list: status filter, next follow-up date shown in red when in the past. Lead page: edit, Lost asks for a reason, opportunities, follow-up log with Log follow-up, Convert to client.
- Convert dialog: name defaults to the company name; on `CLIENT_NAME_TAKEN`, offers "Use a different name" or "Add to existing client".
- Client page: edit, Archive or Restore, contacts, linked projects with Link and Unlink, opportunities, follow-ups, and portal access per contact (Invite shows the copyable link once, Cancel, Remove access).

- [ ] **Step 1:** Write failing Vitest tests: CRM link hidden for Members; overdue follow-up marked; Lost needs a reason; convert clash shows both choices; invite link shown once and gone after closing; follow-ups have no edit or delete control.
- [ ] **Step 2:** Run `cd frontend && npm test -- --run`. Expected: FAIL.
- [ ] **Step 3:** Implement following the existing feature folders and styles.
- [ ] **Step 4:** Run `npm test -- --run`, `npm run lint` and `npm run build`. Expected: all pass.
- [ ] **Step 5:** Stop for developer review, then commit `feat: show the CRM`.

### Task 9: Screens: project Client tab, release sending and client decisions

**Files:**
- Create in `frontend/src/features/portalTeam/`: `useClientWork.ts`, `ProjectClientPage.tsx`, `ScopeVersionForm.tsx`, `ScopeVersionHistory.tsx`, `ReleaseClientCard.tsx`, `ClientTab.test.tsx`
- Modify: `AppRoutes.tsx` (`projects/:projectId/client`), project navigation and header (client name), `features/quality/ReleaseDetail.tsx` (card), `features/reviews/MyReviewsPage.tsx` and `useReviews.ts` ("Client decisions" for `MANAGE_CRM`)

**Interfaces:**
- Client tab: client name or "Not linked to a client"; New scope version (all approved stories ticked, summary required, Send) with the "nobody can see it yet" warning when `hasPortalAccess` is false; history with status, decider, comment, the latest approved marked "Agreed scope"; Withdraw on the open one.
- Release detail: Send to client (Owner, signed-off, linked) and the acceptance status, decider and comment.
- My reviews: Client decisions list linking to the project's Client tab.

- [ ] **Step 1:** Write failing tests: Send disabled without a summary or stories; warning shown without portal access; agreed scope marked; Send to client hidden for Admin and for drafts; client decisions listed for Owners only.
- [ ] **Step 2:** Run `npm test -- --run`. Expected: FAIL.
- [ ] **Step 3:** Implement.
- [ ] **Step 4:** Run `npm test -- --run`, `npm run lint` and `npm run build`. Expected: all pass.
- [ ] **Step 5:** Stop for developer review, then commit `feat: show client work on projects and releases`.

### Task 10: Screens: the portal

**Files:**
- Create in `frontend/src/features/portal/`: `usePortal.ts`, `PortalLayout.tsx`, `PortalHome.tsx`, `PortalProject.tsx`, `ScopeDecision.tsx`, `ReleaseDecision.tsx`, `PortalInviteAccept.tsx`, `Portal.test.tsx`
- Modify: `AppRoutes.tsx` (`/portal`, `/portal/clients/:clientId`, `/portal/clients/:clientId/projects/:projectId`, `/portal/invite`), the post-sign-in redirect

**Interfaces:**
- After sign-in: no organizations and at least one portal client → `/portal` (never the create organization page). Both → the normal app, with a "Client portal" link in the user menu.
- Portal layout: no team navigation; client switcher when the user has several clients.
- Project page: progress bar `stories_done / stories_total`, open scope (summary, stories with acceptance criteria, Approve, Ask for changes with a required comment), pending releases (notes, Accept, Report a problem with a required comment), past decisions. On `409` show the message and reload.
- Invite page reads the token from the fragment, requires sign-in with the invited email, then opens the client.

- [ ] **Step 1:** Write failing tests: portal-only user lands on `/portal`; user with both is not redirected; switcher shown for two clients; comments required; `409` reloads with the message; invite page keeps the token out of the URL path and query.
- [ ] **Step 2:** Run `npm test -- --run`. Expected: FAIL.
- [ ] **Step 3:** Implement.
- [ ] **Step 4:** Run `npm test -- --run`, `npm run lint` and `npm run build`. Expected: all pass.
- [ ] **Step 5:** Stop for developer review, then commit `feat: add the client portal screens`.

### Task 11: Records and acceptance

**Files:**
- Create: `docs/decisions/0009-crm-client-portal.md`
- Modify: `docs/status.md`, `docs/testing/browser-acceptance.md`, `docs/api/openapi.yaml` (check only)

**Interfaces:**
- ADR 0009 covers: clients outside the team and why (approaches B and C rejected); `PortalTx` never setting the organization; read policies by `client_id`; the `SECURITY DEFINER` functions and their checks; frozen scope versions; release acceptance copies; consequences (each new portal field needs deliberate exposure; part B invoices follow the same pattern).
- New browser Part before "Records": create a lead, log a follow-up, add an opportunity, convert it, add a contact, link a project, invite the contact, accept in a second browser profile with that email, see only that project, send a scope version, approve and ask for changes, send a signed-off release, accept and report a problem, see Client decisions, archive the client and see the portal refuse, restore. Add the new audit actions to the Records step. No step marked passed.
- `docs/status.md`: Phase 9 part A built, test counts from the final full run, `V11` not applied, known gaps (no email; invite links copied by hand; client decisions are noticed only on My reviews).

- [ ] **Step 1:** Run the full suites: `cd backend && ./mvnw -q verify`, `cd frontend && npm test -- --run && npm run lint && npm run build`. Expected: all pass. Record the counts.
- [ ] **Step 2:** Write the ADR, browser Part and status update with those counts.
- [ ] **Step 3:** Check `git diff origin/main --stat` and grep the diff for keys, `.env`, `docs/product/` and personal email. Expected: none.
- [ ] **Step 4:** Stop for developer review, then commit `docs: add Phase 9 part A records`.
