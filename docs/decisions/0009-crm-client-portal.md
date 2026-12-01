# ADR 0009: CRM and Client Portal

Status: Accepted for dummy data only
Date: 2026-12-01
Builds on: ADR 0001 to ADR 0008, `docs/superpowers/specs/2026-12-01-phase-9a-client-portal-crm-design.md`

## Context

The developer runs a services business: each client's work is a project inside one organization. There was no record of leads, clients or what was said to them, and clients could not see their projects, agree to scope or accept what was delivered. Every existing table's security rule is `organization_id = brain.current_org_id()`, so anyone placed inside the organization could read every client's projects and all internal work.

## Decision

**CRM**

- A new `crm` module keeps leads, clients, contacts, opportunities, follow-ups and client-project links. Only Owner and Admin can use it (new permission `MANAGE_CRM`). Members and Viewers see only the client name of a project.
- A lead is won only by **Convert to client**, which creates a client (or attaches to an existing one when the name is taken), adds a contact, and moves the lead's opportunities and follow-ups. A lost lead needs a reason.
- Follow-ups are append-only for `brain_app`: a correction is a new entry.
- A project belongs to at most one client.

**Clients sit outside the team**

- Client users are never organization members. A new `portal` module owns portal invites, client users, scope versions and release acceptances.
- `PortalTx` sets `app.current_user_id` and a new `app.current_client_id`, and never `app.current_org_id`. Every organization table therefore shows a portal request nothing, whatever the code asks for. No portal code uses `OrgTx`, and no team code uses `PortalTx`.
- The portal reads only its own tables, through read policies on `client_id = brain.current_client_id()` that also require the project to be linked to that client, plus one `SECURITY DEFINER` function, `brain.portal_projects()`, for a project's name, status and story progress.
- Client decisions, invite acceptance and portal audit go through narrow `SECURITY DEFINER` functions. They run as `brain_migrator`, which has no `BYPASSRLS`, so `V11` adds `brain_migrator` policies limited to rows of clients the signed-in user is a client user of, or to the one invite being accepted.
- Portal invites work like team invites: one-time links for 7 days, only a hash stored, the token in the URL fragment, the signed-in email must match, and every invalid accept returns the same `404`. Archiving a client turns its access off until it is restored. Deleting a contact removes its invites and access.

**Scope and release decisions**

- A scope version is a frozen copy of chosen approved stories plus a summary, sent by the project's Project Manager (Owner fallback, through the team approver rules). One is open per project; sending another withdraws it. A client contact approves it, or asks for changes with a comment, naming the version number they saw.
- The Owner sends a signed-off release to the client. Its name, notes and sign-off time are copied, so later changes never reach the client. A client contact accepts it or reports a problem with a comment. The decision is final.
- Team members cannot decide for the client, and there is no Owner fallback for client decisions.

## Consequences

- Isolation keeps its two layers without changing any earlier table's policies.
- Each new thing the portal shows needs a deliberate read path: a portal table, a copy, or a narrow function. Part B invoices follow the same pattern.
- Part B can attach proposals to opportunities and contracts to approved scope versions.
- There is no email: invite links are copied by hand, and the team notices client decisions on **My reviews**.

## Alternatives rejected

- **A Client access role with a per-project check on every table:** a risky migration of about 30 tables, where one missed table leaks another client's data.
- **A Client access role filtered only in app code:** breaks the two-layer rule of ADR 0001.
- **Approving the live story list:** it can change after approval and proves nothing.
