# Phase 9 Part A: CRM and Client Portal Design

Status: Draft, waiting for the developer's approval
Date: 2026-12-01
Builds on: Phase 8 design (`2026-11-30-phase-8-qa-delivery-design.md`), ADR 0001 to ADR 0008
Roadmap line: "Client and commercial modules: Client portal, CRM, proposals, billing" (this is part A; part B is proposals, contracts, billing, profitability and reporting)

## 1. Intent

The developer runs a services business. Each client's work is a project inside the developer's one organization. Today there is no record of who the clients are, how a lead became a client, or what was said to them. Clients also have no way to see their project or to formally agree to its scope and accept what was delivered. Phase 8 left client acceptance of releases to this phase.

Part A adds two things:

1. **CRM.** Leads, clients, contacts, lead status, opportunities and follow-up history, kept by the Owner and Admins.
2. **Client portal.** A client contact signs in and sees only their own client's projects: progress, scope waiting for approval and releases waiting for acceptance. The contact approves scope and accepts releases there.

## 2. Goals

1. Owner and Admin keep leads with a status (New, Contacted, Qualified, Won, Lost), opportunities and a follow-up log.
2. A won lead becomes a client in one step, keeping its history. A client can also be created directly.
3. A client has contacts and is linked to one or more projects. A project belongs to at most one client.
4. The Owner or an Admin invites a contact to the portal with a one-time link. The contact signs in and sees only the projects linked to their client.
5. The team sends a **scope version**: a frozen copy of chosen approved stories plus a written summary. A client contact approves it or asks for changes with a comment.
6. The team sends a signed-off release to the client. A client contact accepts it or reports a problem with a comment.
7. Every client decision records who made it and when, and is audited.
8. Phases 1 to 8 keep working unchanged for team members.

## 3. Non-goals

- Proposals, contracts, quotations, invoices, payments, profitability and reporting. These are part B.
- Email sending of any kind, including invites and reminders. There is no custom SMTP yet, so invite links are copied by hand, as for team invites.
- Clients seeing tasks, agent runs, AI costs, code, pull requests, team members, the audit log or internal defects.
- Clients creating organizations (that is Phase 10 SaaS).
- AI agents in the CRM or portal. Part A is plain records and decisions.
- CRM data in MCP. Contact details stay out of agent context.
- Importing contacts or leads from other tools, and email or calendar sync.

## 4. Anti-goals

These would make part A a failure even if it works:

- A client user able to read any internal table, or any data of another client, through any API or SQL path.
- A client approving something different from what they were shown.
- A team member recording a client's decision for them, including through the Owner fallback.
- Changing the security rules of the roughly 30 existing tables to make room for clients.
- A CRM so heavy that the developer keeps leads in a spreadsheet instead.

## 5. Constraints

- 8 GB M1 laptop, dummy data only, public GitHub repository with no keys or personal email.
- Spring keeps all data, permission and approval decisions. Both the app and the database guard data (ADR 0001).
- Migrations up to `V10` are merged; `V9` and `V10` are not applied to Supabase yet. Part A adds `V11` and must not edit earlier migrations.
- Modules call each other only through their `api` packages (ArchUnit).
- Part B must be able to attach proposals and contracts to opportunities and scope versions, and show invoices in the portal, without redesigning part A.

## 6. Approaches

Three ways to give clients access were considered. The developer chose **A**.

- **A. Clients sit outside the team (chosen).** Client users are never organization members. Portal requests go through their own entry point, which sets "this client user" and never sets the organization. Every internal table already matches no rows without an organization, so the database keeps clients out of internal data on its own. The portal reads only its own tables, plus one database function that returns a project's name, status and story progress for the client's own projects. Trade-off: the portal shows only what is deliberately exposed, so each new portal field costs a little extra work.
- **B. A Client access role, with every table limited by project.** Clients join as members, and a per-project check is added to the security rule of about 30 existing tables. Rejected: a large, risky migration in which one missed table would leak another client's data.
- **C. A Client access role, filtered in app code only.** Smallest build. Rejected: it breaks the two-layer rule of ADR 0001, and one missed check leaks data.

Scope approval was also discussed. The developer agreed on a **frozen copy** of approved stories plus a summary, instead of approving the live story list (which can change after approval and proves nothing) or waiting for part B contracts.

## 7. Design

### 7.1 Modules

- **`crm`** (new): leads, clients, contacts, opportunities, follow-ups, and client-to-project links. Its `api` package lets other modules ask "which client owns this project?" and "which projects belong to this client?".
- **`portal`** (new): client portal access (invites and client users), scope versions, release acceptances, and the portal entry point. It reads stories through the `requirement` module's `api` and releases through the `delivery` module's `api`.

### 7.2 Who can do what (team side)

- **CRM:** only Owner and Admin can see and edit leads, clients, contacts, opportunities and follow-ups. Members and Viewers see only the client's name on a project they can already see. *(Developer agreed.)* A new permission `MANAGE_CRM` is given to `OWNER` and `ADMIN` in `Role.java` and in the frontend role map.
- **Linking projects to clients and portal invites:** Owner and Admin.
- **Sending a scope version:** a person with the **Project Manager** job role on the project, with the Owner fallback and the organization's self-approval setting ignored (sending is not approving). *(Claude's call, following the "matching job role acts" rule.)*
- **Sending a release to the client:** Owner, since the Owner signs releases off. *(Claude's call.)*

### 7.3 CRM records

- **Lead:** company name, contact name, email, phone (all optional except company name), source (free text), status `NEW`, `CONTACTED`, `QUALIFIED`, `WON`, `LOST`, lost reason (required for Lost), owner (a team member, optional), notes. Status can move freely between the open statuses. `WON` is set only by **Convert to client**.
- **Convert to client:** creates a client from the lead (company name becomes the client name), creates a first contact from the lead's contact fields if a name is given, moves the lead's opportunities and follow-ups to the client, sets the lead to `WON` and keeps a link from the lead to the client. The lead stays readable. One step, audited. If a client with the same name exists, the person chooses on the convert screen: rename the new client, or attach the lead to the existing client. *(Claude's call.)*
- **Client:** name (unique per organization, case-insensitive), status `ACTIVE` or `ARCHIVED`, notes, the lead it came from (optional). Archiving a client removes all portal access for its contacts at once; it does not touch its projects.
- **Contact:** belongs to one client. Name, email, phone, job title. Email is required to invite the contact to the portal.
- **Opportunity:** belongs to a lead or a client (exactly one). Title, estimated value (number) and currency (default `INR`), stage `OPEN`, `WON`, `LOST`, expected close date, linked project (optional, for won work; only a client's opportunity can link a project, and the project must be linked to that same client). Part B attaches proposals to opportunities.
- **Follow-up:** belongs to a lead or a client (exactly one), optionally to one of its opportunities. Kind `CALL`, `EMAIL`, `MEETING`, `NOTE`, summary, when it happened, next follow-up date (optional), who logged it. Follow-ups are append-only; a correction is a new entry. *(Claude's call: history should not be rewritten, as with reviews.)* The leads list shows each lead's next follow-up date, so overdue ones stand out.
- **Client projects:** links a client to projects. A project has at most one client. Linking and unlinking are audited. Unlinking hides the project from the portal at once, but keeps its scope versions and acceptances.
- Every create, update, convert, archive and link is audited.

### 7.4 Portal access

- **Invite:** from a contact on the client page, Owner or Admin creates a portal invite. It works like a team invite (ADR 0002): one-time link, 7 days, only a SHA-256 hash stored, the token in the URL fragment, the signed-in email must match the contact's email, and every invalid accept returns the same `404`. A pending invite can be cancelled. Supabase **Confirm email** must stay on.
- **Client user:** accepting creates a client user that links the Supabase user to the contact. A person can be a client user of several clients, and can also be a team member elsewhere. A client user is never an organization member.
- **Revoke:** Owner or Admin can remove a contact's portal access. Archiving the client or removing the contact also removes it. A revoked user's next portal request gets `404`.
- **Signing in:** clients use the same Supabase sign-in, JWT checks and profile creation (`/api/v1/me` creates the profile; no organization is created on sign-in today, and that stays). After sign-in, the app asks Spring what the user can open (organizations and portal clients). A user with only portal access goes straight to `/portal` and never sees the "create organization" screen. A user with both sees a switcher.
- **Choosing a client:** portal endpoints live under `/api/v1/portal/clients/{clientId}/...`. `PortalTx` runs only there, and team endpoints keep using `OrgTx`, which refuses a user who is not a member. *(Claude's call.)*
- **Archive and restore:** archiving a client is a status check, not a deletion, so restoring the client brings its client users back. Revoking one contact's access removes that client user; it needs a new invite. *(Claude's call.)*

### 7.5 How the portal stays isolated

- A new `PortalTx`, like `OrgTx`, runs each portal request in one transaction. It checks, through a narrow database function, that the signed-in user is an active client user of an active client. It then sets `app.current_user_id` and a new `app.current_client_id`. It **never** sets `app.current_org_id`.
- Because every internal table's policy is `organization_id = brain.current_org_id()`, a portal transaction sees no internal rows at all, even if code tries.
- The portal's own tables (`client_users`, `scope_versions`, `release_acceptances`) carry `client_id` and have two policies: the normal organization policy for team requests, and a read policy `client_id = brain.current_client_id()` for portal requests. Portal writes (decisions) go only to rows the portal policy allows, and only to the decision columns. *(The builder chooses between a column-limited update policy and a narrow `SECURITY DEFINER` function, following the existing pattern.)*
- **Project summary:** one `SECURITY DEFINER` function, `brain.portal_projects()`, returns, for the current client only: project id, name, status, stories in scope, stories done. It checks the client user again inside itself and reads only projects linked to that client. Nothing else from internal tables is exposed.
- **Story progress:** counts the stories in the project's latest **approved** scope version, since that is what the client agreed to. If no version is approved yet, it counts the project's live approved and converted stories. A story is done when the task it was converted to (`story_drafts.task_id`, one task per story) is `DONE`. A story not yet converted, or whose task was deleted, is not done. Frozen scope versions keep each story's id for this. *(Claude's call.)*
- **Release content in the portal** is a copy made when the release is sent (7.7), so the portal never reads the internal `releases` table.
- **Portal audit:** portal decisions are written to `audit_events` under the client's organization through a narrow `SECURITY DEFINER` function, with the client user as the actor and marked as coming from the portal.
- Tests must prove that a portal transaction reads zero rows from internal tables, that client A's user cannot see client B's projects, scope or releases, and that a revoked user is refused.

### 7.6 Scope versions

- From the project's new **Client** tab, a Project Manager (or the Owner fallback) creates a scope version: they pick from the project's approved and converted stories (all ticked by default) and write a summary (required, up to 10,000 characters).
- **Send** freezes it: the chosen stories' ids, titles, "as a / I want / so that", acceptance criteria and priority are copied into the version, numbered 1, 2, 3 per project. The project must be linked to an active client. Sending is allowed even if no contact has portal access yet; the screen warns that nobody can see it until a contact is invited. The same applies to sending a release. *(Claude's call.)*
- Status: `SENT`, then `APPROVED` or `CHANGES_REQUESTED` by a client contact, or `WITHDRAWN` by the team. Only one `SENT` version per project; sending a new one withdraws the open one. Decided versions are never changed.
- **Client decision:** any client user of the project's client can approve, or ask for changes with a required comment. The decision must name the version number the contact saw; a stale decision returns `409`. Team members cannot decide, and there is no Owner fallback. *(Developer agreed: the client decides.)*
- The project's Client tab shows all versions, their status, who decided and the comment. The latest approved version is marked as the agreed scope. Part B contracts will point to an approved scope version.

### 7.7 Release acceptance

- On a signed-off release of a project linked to a client, the Owner clicks **Send to client**. This creates a release acceptance that copies the release `name`, `notes` and `signed_off_at` (all stored on `releases` since Phase 8; the notes are plain text written for clients and edited by a person before sign-off), and sets its status to `PENDING`. A release is sent at most once.
- A client contact **accepts** it, or **reports a problem** with a required comment. The decision is final. If a problem needs fixing, the team uses Report defect as today, and a later release is sent.
- The release screen shows the acceptance status, who decided and the comment.
- Known issues are whatever the release notes already list. No internal defect list is shown. *(Developer agreed.)*

### 7.8 Telling the team about client decisions

- **My reviews** gets a "Client decisions" list for Owners and Admins, showing scope changes requested and release problems reported in the last 30 days, linking to the project. *(Claude's call: there is no email, so this is where the team notices.)*

### 7.9 Screens

**Team side**
- **CRM** in the navigation (Owner and Admin only): Leads (list with status filter and next follow-up date; lead page with details, opportunities, follow-ups and Convert to client) and Clients (list; client page with contacts and portal access, linked projects, opportunities and follow-ups).
- **Project:** client name in the header, and a **Client** tab with scope versions (create, send, withdraw, history) and sent releases with their acceptance status.
- **Release page:** Send to client and the acceptance status.
- **My reviews:** Client decisions.

**Portal (`/portal`)**
- Project list with name, status and a progress bar (stories done out of stories in scope).
- Project page: scope waiting for approval (summary and stories, Approve or Ask for changes), releases waiting for acceptance (notes, Accept or Report a problem), and the history of past decisions.
- A plain layout with no team navigation.

### 7.10 Records

New tables in `V11`, all organization-scoped with RLS forced, following the existing patterns (composite organization keys, `version` columns, check constraints):

- `leads`, `clients`, `contacts`, `opportunities`, `follow_ups` (append-only for `brain_app`), `client_projects` (unique project).
- `client_portal_invites`, `client_users`.
- `scope_versions` (with `client_id`, the frozen stories as JSON, number, summary, status, sent by, decided by, decided at, comment) and `release_acceptances` (with `client_id`, the copied name, notes and sign-off date, status, decided by, decided at, comment).
- New functions: `brain.current_client_id()`, the client user check used by `PortalTx`, `brain.portal_projects()` and the portal audit function.
- New permission `MANAGE_CRM`.
- An ADR `0009-crm-client-portal.md` records approach A and the portal isolation rule.

## 8. Testing

- **Spring:** CRM rules (lead statuses, lost reason, convert moving opportunities and follow-ups, unique client names, one client per project, append-only follow-ups, Owner and Admin only); portal invites (email match, one-time, expiry, cancel, same `404`); `PortalTx` (no organization set, revoked and archived refused); isolation (zero internal rows in a portal transaction, client A cannot see client B); scope versions (Project Manager and Owner fallback, freeze, one open version, stale decision `409`, comment required, team cannot decide); release acceptance (Owner only, signed-off only, once only, final decision); audit of every change and decision; RLS on every new table; ArchUnit module rules.
- **Frontend:** CRM screens, Client tab, release Send to client, My reviews client decisions, portal screens, and routing for portal-only users.
- **Browser:** a new Part in `docs/testing/browser-acceptance.md`, not marked passed until the developer runs it.

## 9. Left to the builder

- Exact API paths, page layout and list limits.
- Column-limited update policy versus `SECURITY DEFINER` function for portal decisions.
- How the "what can I open" answer is added (extend the existing current-user endpoint or add one).
- Dummy seed data for manual testing.
