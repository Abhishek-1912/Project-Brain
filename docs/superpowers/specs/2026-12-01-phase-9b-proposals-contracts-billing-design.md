# Phase 9 Part B: Proposals, Contracts and Billing Design

Status: Draft, waiting for the developer's approval
Date: 2026-12-01
Builds on: Phase 9 part A design (`2026-12-01-phase-9a-client-portal-crm-design.md`), ADR 0001 to ADR 0009
Roadmap line: "Client and commercial modules: Client portal, CRM, proposals, billing". PRD addendum section 6 adds contracts and profitability, and the roadmap notes add reporting.

## 1. Intent

The developer runs a services business. Part A gave them leads, clients, opportunities, a client portal, frozen scope versions and release acceptance. They still have no way to put a price in front of a client, agree terms, bill for the work or see whether the client has paid. Today that happens in documents and spreadsheets outside Project Brain.

The remaining commercial work was split in two with the developer:

- **Part B (this design):** proposals, quotations, contracts with payment milestones, invoices, payment records, and online payment in the client portal through Razorpay.
- **Part C (later):** project profitability (estimated and actual cost, AI API costs, infrastructure and developer costs, revenue, gross margin) and reporting. Part C reads part B's revenue through the `billing` module's `api`.

## 2. Goals

1. Owner and Admin write a **quotation** (priced lines, optional tax line, valid-until date) and a **proposal** (scope, deliverables, timeline, technical approach, pricing from a quotation) for an opportunity, and record whether it was accepted.
2. Owner and Admin draft a **contract** for a client's project. It points to an approved scope version and holds ownership, confidentiality and payment terms and a list of **payment milestones**.
3. The Owner sends the contract to the client. A client contact accepts it or asks for changes in the portal.
4. One click turns a milestone of an accepted contract into a draft **invoice**. An invoice can also be written by hand.
5. Sent invoices get numbers that run in sequence (`INV-2026-0001`). The client sees them in the portal.
6. Owner and Admin record payments that come in by bank transfer, UPI, cash or cheque. The invoice moves to Partly paid or Paid.
7. A client contact can click **Pay** on an invoice in the portal. While no payment gateway is set up, the portal says "Online payment is not set up yet". Once the developer adds Razorpay keys (later), the same endpoints take payments.
8. Every create, send, decision, payment and cancellation is audited.
9. Phases 1 to 9A keep working unchanged.

## 3. Non-goals

- Profitability, cost entry, AI cost conversion and reports. These are part C.
- The real Razorpay calls. The developer has no Razorpay account or keys yet. Part B builds the endpoints, records and screens behind a payment gateway switch that is off. The Razorpay code is added once keys exist.
- Full GST tax invoices (GSTIN rules, CGST/SGST or IGST split, e-invoicing). An invoice has one optional tax line with a label and a percent. *(Developer agreed: plain invoice for now.)*
- Refunds and credit notes. Refunds are done in the gateway dashboard or bank, and noted by hand.
- Subscription billing (PRD 3.2 and 7). That is Phase 10.
- Email sending. As in part A, nothing is emailed. The team shares printable pages by hand, and clients see invoices and contracts in the portal.
- PDF generation. Quotations, proposals, contracts and invoices get a clean printable page, and the browser's "Save as PDF" does the rest. *(Claude's call: no PDF library on an 8 GB laptop.)*
- E-signatures. A client contact's Accept in the portal, with name and time recorded, is the acceptance.
- AI drafting of proposals. Part B is plain records.
- Leads using the portal. Leads have no portal access, so the team records a proposal's or quotation's outcome.
- Several currencies on one invoice, or currency conversion. Each document has one currency, `INR` by default.

## 4. Anti-goals

These would make part B a failure even if it works:

- A client seeing another client's contracts, invoices or payments, or any draft, through any API or SQL path.
- An invoice or contract changing after the client was sent it. This includes the seller's or client's details changing under it.
- An invoice marked paid without a matching payment record, or a gateway payment recorded without its signature being checked.
- A payment secret key in the frontend, the repository or a log.
- Two invoices with the same number, or numbers used by drafts that are later deleted.
- A team member accepting a contract for the client, including through the Owner fallback.
- Changing the security rules of existing tables to make room for billing.

## 5. Constraints

- 8 GB M1 laptop, dummy data only, public GitHub repository with no keys or personal email.
- Spring makes all data, permission and money decisions. Both the app and the database guard data (ADR 0001).
- Migrations up to `V11` are merged. `V9` to `V11` are not applied to Supabase yet. Part B adds `V12` and must not edit earlier migrations.
- Modules talk only through their `api` packages (ArchUnit).
- Portal isolation follows ADR 0009. `PortalTx` never sets the organization. Portal reads use `client_id` policies that also require the project to be linked to that client. Portal writes go through narrow `SECURITY DEFINER` functions running as `brain_migrator`.
- Money is stored as `numeric(14, 2)` and handled as `BigDecimal`, never as floating point.

## 6. Approaches

Three ways to build part B were considered. The developer chose **1**.

- **1. Two new modules, with invoices shown directly in the portal (chosen).** A `commercial` module holds quotations, proposals and contracts. A `billing` module holds invoices, payments, numbering and the payment gateway switch. A sent invoice or contract is never edited (a mistake means cancelling or withdrawing it and issuing a new one), so the portal reads the tables directly through `client_id` read policies, as part A does for scope versions. Trade-off: two modules to wire up, but each stays small, and part C can read revenue from `billing`'s `api` alone.
- **2. One `commercial` module for everything.** Less wiring, but one module would hold documents, money and gateway code, and part C would depend on all of it. Rejected.
- **3. The portal reads frozen copies of invoices** (like release acceptances in part A). Payments keep changing an invoice's status after it is sent, so the copy would need syncing, which doubles the places money state lives. Rejected.

Payments were also discussed. The developer wants clients to pay in the portal through Razorpay, and also wants payments recorded by hand. Because there are no Razorpay keys yet, the developer asked for the endpoints now and the Razorpay calls later.

## 7. Design

### 7.1 Modules

- **`commercial`** (new): quotations, proposals, contracts and contract milestones. It reads opportunities and clients through `crm`'s `api` and scope versions through `portal`'s `api`. Its `api` lets `billing` read an accepted contract's milestone and mark it invoiced.
- **`billing`** (new): organization billing settings, invoices and their lines, invoice numbering, payments, payment orders, and the `PaymentGateway` switch. Its `api` exposes, for part C, each project's invoiced and received totals.
- **`portal`** (existing): gains portal endpoints for contracts, invoices and payment orders. It calls `commercial` and `billing` through their `api` packages, inside `PortalTx`.

### 7.2 Who can do what

- A new permission `MANAGE_COMMERCIAL` is given to `OWNER` and `ADMIN` in `Role.java` and the frontend role map. It covers quotations, proposals, contract drafts, invoices, manual payments and billing settings. *(Claude's call: separate from `MANAGE_CRM` so the two can split later, but the same people for now.)*
- **Sending or withdrawing a contract:** **Owner only**, because it commits the business. *(Claude's call.)*
- **Sending an invoice:** Owner or Admin.
- **Cancelling a sent invoice** and **voiding a manual payment:** Owner only, with a reason. *(Claude's call: these undo money records.)*
- **Billing settings** (seller details): Owner only.
- Members and Viewers see none of part B. *(Claude's call, matching part A's CRM rule.)*
- **Client decisions** (accept a contract or ask for changes) are made only by the project client's portal users. There is no team or Owner fallback, as in part A.
- No agents act in part B, so the "agent does, human approves" rule has nothing to approve here. Every send and money change is audited, which is the traceable approval record (development rule 9).

### 7.3 Billing settings

One row per organization, edited by the Owner: legal name, address, tax id (free text, for example a GSTIN), payment instructions (free text, for example bank details shown on the invoice), default currency (`INR`), default tax label and percent (for example "GST" and `18.00`, both optional) and payment terms in days (default 15).

Clients gain two optional columns in `V12`: billing address and tax id. These are edited on the client page.

Sending an invoice or contract **copies** the seller and client details into it, so later edits never change a sent document.

### 7.4 Quotations

- Belongs to an opportunity (of a lead or a client). Title, currency, valid-until date, notes, and **lines**: description, quantity (`numeric(10, 2)`, more than 0), unit price (0 or more). There is at most one tax line: label and percent from 0 to 100.
- Spring works out the line amounts, subtotal, tax and total, rounding half up to 2 decimals per line and on the tax. It stores them so the totals never drift.
- Status: `DRAFT` (editable), `SENT`, then `ACCEPTED` or `REJECTED` as recorded by the team, or `EXPIRED`. Expired is shown when the valid-until date has passed and it was not decided; it is worked out when read, not stored. *(Claude's call.)* Sending freezes the lines.
- Numbered when sent: `QUO-2026-0001` (see 7.8).
- **Revise** copies a sent quotation into a new draft and marks the old one `SUPERSEDED`.
- Printable page.

### 7.5 Proposals

- Belongs to an opportunity. Title, and sections: **scope summary**, **deliverables** (a list of short items), **timeline** (a list of phases, each with a name, an optional start and end date and a note), **technical approach** (text up to 20,000 characters) and **pricing**, which is one quotation of the same opportunity (optional while drafting, required to send).
- Status: `DRAFT` (editable), `SENT`, `ACCEPTED`, `REJECTED`, `WITHDRAWN`, `SUPERSEDED`. Only one `SENT` proposal per opportunity. **Revise** works as for quotations.
- Sending a proposal also sends its quotation if that is still a draft. Recording the proposal as accepted or rejected does the same to its quotation. While a sent proposal uses a quotation, that quotation's outcome can only be recorded through the proposal. *(Claude's call.)*
- Accepting a proposal does **not** change the opportunity's stage. The team still moves it to Won in the CRM. *(Claude's call: keeps part A's rules as they are.)*
- Printable page that includes the quotation.

### 7.6 Contracts and milestones

- Belongs to a client and one of that client's projects, and points to an **approved scope version** of that project (required). It may also point to the accepted proposal it came from.
- Fields: title, start date, currency, **ownership terms**, **confidentiality terms** and **payment terms** (text, each up to 20,000 characters, required to send), and a total that equals the sum of the milestones.
- **Milestones:** numbered 1, 2, 3, each with a title, an amount (more than 0) and a due date or a "due when" note (for example "on release acceptance"). At least one is needed to send. Milestone amounts and the contract total are **before tax**; the invoice adds tax. *(Claude's call: the usual "plus GST" practice. Part C compares subtotals.)*
- Status: `DRAFT` (editable), `SENT`, then `ACCEPTED` or `CHANGES_REQUESTED` by a client contact, or `WITHDRAWN` by the team. Sending freezes the terms and milestones and copies the seller and client details. Each contract gets a per-project number (1, 2, 3), as scope versions do. Only one `SENT` contract per project at a time. A project can have several accepted contracts, for example a second phase.
- **Client decision** in the portal: accept, or ask for changes with a required comment. The decision names the contract number the contact saw, and a stale decision returns `409`. It is final. Changes mean a new contract.
- The scope version a contract points to must be `APPROVED` when the contract is sent. Decided scope versions never change, so it stays approved. The portal decision re-checks that the project is still linked to the client.
- **Withdraw** works only on a `SENT` contract. An accepted contract cannot be withdrawn or ended in part B. Further work gets a new contract. *(Claude's call.)*

### 7.7 Invoices

- Belongs to a client and one of that client's projects. Lines, one optional tax line, currency, issue date (set on send), due date (issue date plus payment terms, editable while a draft) and notes.
- **From a milestone:** on an accepted contract, "Create invoice" on a milestone makes a draft invoice with one line (the milestone title and amount), the contract's currency and the default tax. The milestone records that invoice. A milestone can have only one invoice that is not cancelled. *(Claude's call: one invoice per milestone keeps "what is billed" simple.)*
- Spring works out the totals as for quotations.
- Status: `DRAFT`, `SENT`, `PARTLY_PAID`, `PAID`, `CANCELLED`. Drafts can be edited or deleted. **Overdue** is worked out when read (sent or partly paid, and past the due date), not stored.
- **Cancel:** Owner only, reason required, only while no payment is recorded against it (voided payments excepted). Cancelling frees its milestone for a new invoice. An invoice with a gateway payment can therefore never be cancelled in part B. That is intended, since refunds are out of scope. *(Claude's call.)*
- **Amount paid** is kept on the invoice and changed in the same transaction as every payment or void. Status follows it: 0 means `SENT`, between 0 and the total means `PARTLY_PAID`, the total or more means `PAID`.
- Printable page.

### 7.8 Numbering

- Quotations and invoices use a per-organization, per-year counter: `INV-2026-0001`, `QUO-2026-0001`. The prefix is fixed in part B.
- The number is given **when the document is sent**, inside the send transaction, by locking that organization's counter row (`SELECT ... FOR UPDATE`). Drafts have no number, so deleting a draft never leaves a gap, and two sends cannot get the same number. A unique constraint backs this up.
- The year is the issue date's year in `Asia/Kolkata`. *(Claude's call.)*

### 7.9 Payments

**Records**

- Belongs to an invoice. Amount (more than 0), method (`BANK_TRANSFER`, `UPI`, `CASH`, `CHEQUE`, `OTHER`, `GATEWAY`), date received, reference (for example a UTR number), note, and who recorded it (empty for gateway payments). Gateway payments also store the gateway name, gateway order id and gateway payment id (unique).
- **Manual payment:** Owner or Admin, only on a `SENT` or `PARTLY_PAID` invoice, and the amount must not exceed the amount still due.
- Payments are append-only. A wrong manual payment is **voided** by the Owner with a reason, on a `SENT`, `PARTLY_PAID` or `PAID` invoice. The row stays, is shown struck through, and stops counting. The amount paid and the status are worked out again, so `PAID` can go back to `PARTLY_PAID` or `SENT`. Gateway payments cannot be voided in part B.
- A gateway payment that arrives after the invoice was already paid by hand is still recorded, because the money did move. The invoice shows **Overpaid** to the team so they can refund by hand. Overpaid is worked out when read (amount paid more than the total), not stored. A gateway payment's amount is checked against its **payment order's** amount (what the client was asked to pay), not against the amount due now. *(Claude's call.)*

**Online payment (gateway switch)**

- A `PaymentGateway` interface in `billing` has three operations: create an order for an amount, verify a checkout result (order id, payment id, signature), and verify a webhook message. Only Spring holds gateway secrets, read from environment variables that are never printed or logged.
- Setting `payments.gateway` chooses the implementation. Part B ships **`none`** (the default), which reports "not configured". A Razorpay implementation is added later, when the developer has keys. Tests use a fake gateway that exists only in test code.
- **Payment orders** are recorded per attempt: invoice, client, amount (the amount due when created), currency, gateway order id, status `CREATED`, `PAID` or `FAILED`, who started it and when.
- **Flow once a gateway is set up:** the portal asks Spring for an order → Spring records it, creates it with the gateway and returns the order id and the public key id → the browser opens the gateway checkout → the browser sends the result to Spring → Spring verifies the signature with the gateway, then records the payment through a narrow function. This step is idempotent on the gateway payment id. A webhook endpoint does the same from the gateway's side, so a payment is not lost if the browser closes. It needs a public address, so it only works on a hosted environment.
- With `none`, the portal still shows the invoice and the amount due. The Pay button shows "Online payment is not set up yet. Please use the payment instructions on the invoice." The order endpoint returns `503` with code `PAYMENTS_NOT_CONFIGURED`.

### 7.10 Endpoints

The developer asked for the endpoints to be listed. Team paths are under `/api/v1/organizations/{orgId}`. Portal paths are under `/api/v1/portal/clients/{clientId}`. Exact request and response fields are left to the builder.

**Team: commercial**

| Method | Path | Who |
|---|---|---|
| GET, POST | `/quotations` (list by opportunity; create) | Owner, Admin |
| GET, PUT, DELETE | `/quotations/{id}` (draft only for PUT and DELETE) | Owner, Admin |
| POST | `/quotations/{id}/send`, `/revise`, `/record-outcome` | Owner, Admin |
| GET, POST | `/proposals` | Owner, Admin |
| GET, PUT, DELETE | `/proposals/{id}` | Owner, Admin |
| POST | `/proposals/{id}/send`, `/revise`, `/withdraw`, `/record-outcome` | Owner, Admin |
| GET, POST | `/contracts` (list by project or client; create) | Owner, Admin |
| GET, PUT, DELETE | `/contracts/{id}` (milestones are edited with the draft) | Owner, Admin |
| POST | `/contracts/{id}/send` | Owner |
| POST | `/contracts/{id}/withdraw` (sent only) | Owner |
| POST | `/contracts/{id}/milestones/{milestoneId}/invoice` | Owner, Admin |

**Team: billing**

| Method | Path | Who |
|---|---|---|
| GET, PUT | `/billing-settings` | GET Owner and Admin; PUT Owner |
| GET, POST | `/invoices` (filter by client, project, status, overdue) | Owner, Admin |
| GET, PUT, DELETE | `/invoices/{id}` (draft only for PUT and DELETE) | Owner, Admin |
| POST | `/invoices/{id}/send` | Owner, Admin |
| POST | `/invoices/{id}/cancel` | Owner |
| POST | `/invoices/{id}/payments` (manual payment) | Owner, Admin |
| POST | `/payments/{paymentId}/void` | Owner |
| GET | `/payment-gateway` (is online payment set up: yes or no, gateway name) | Owner, Admin |

**Portal**

| Method | Path | Notes |
|---|---|---|
| GET | `/contracts`, `/contracts/{id}` | sent and decided only, linked projects only |
| POST | `/contracts/{id}/decision` | accept, or ask for changes with comment; names the contract number |
| GET | `/invoices`, `/invoices/{id}` | not drafts; includes lines, payments that are not voided, amount due |
| POST | `/invoices/{id}/payment-orders` | `503 PAYMENTS_NOT_CONFIGURED` while the gateway is `none` |
| POST | `/invoices/{id}/payment-orders/{orderId}/confirm` | gateway order id, payment id, signature; Spring verifies |

**Gateway webhook**

| Method | Path | Notes |
|---|---|---|
| POST | `/api/v1/payments/webhooks/{gateway}` | no sign-in; signature checked by the gateway implementation; returns `404` while the gateway is `none` |

### 7.11 How the portal stays isolated

- `contracts`, `contract_milestones`, `invoices`, `invoice_lines` and `payments` carry `client_id` and have the normal organization policy for team requests. They also have a portal read policy: `client_id = brain.current_client_id()`, the project linked to that client, and status not `DRAFT` (for milestones and lines, through their parent). Voided payments are hidden from the portal.
- Quotations and proposals have **no** portal policy. Clients never see them in part B.
- Portal writes go only through narrow `SECURITY DEFINER` functions, following part A:
  - `brain.portal_decide_contract(contract, number, accept, comment)`
  - `brain.portal_create_payment_order(invoice, gateway_order_id, amount)`, which checks that the invoice is the client's, is not cancelled or paid, and that the amount equals the amount due
  - `brain.record_gateway_payment(gateway, order_id, payment_id, amount)`, used by both the confirm step and the webhook. It records the payment and updates the invoice once per gateway payment id. The webhook has no signed-in user, so this function finds the order by gateway order id and checks the amount against it.
  - These run as `brain_migrator`. As in `V11`, they need `brain_migrator` policies limited to the rows they touch.
- **The webhook's transaction** has no signed-in user and sets no organization or client. Spring sets one setting, `app.current_gateway_order_id`, in the same way `V11` uses `app.current_portal_invite_hash` for invite accepts. The `brain_migrator` policies for `record_gateway_payment` allow only the payment order with that gateway order id, its invoice, its payments and the audit row. The confirm step from the portal uses the same function.
- Portal decisions and payments are audited through the existing portal audit function. `audit_events.actor_id` must name a profile, so a gateway payment is audited with the client user who started the payment order as the actor, and is marked as coming from the gateway. *(Claude's call: no system profile and no change to the audit table.)*
- Tests must prove: a portal transaction reads zero rows from quotations, proposals and drafts; client A cannot see client B's contracts, invoices or payments; an unlinked project's invoices disappear from the portal; a revoked user is refused; and the payment functions refuse another client's invoice or a wrong amount.

### 7.12 Telling the team

- **My reviews → Client decisions** (from part A) also lists contracts with changes requested and online payments received in the last 30 days, for Owner and Admin.
- The invoices list shows overdue and overpaid invoices so they stand out.

### 7.13 Screens

**Team side**
- **CRM → opportunity page:** Quotations and Proposals sections (create, edit draft, send, revise, record outcome, print).
- **Billing** in the navigation (Owner and Admin): Invoices (list with filters; invoice page with lines, payments, Record payment, Send, Cancel, Void, print) and Settings (billing settings, and whether online payment is set up).
- **Client page:** billing address and tax id; that client's contracts and invoices.
- **Project → Client tab:** Contracts (create from an approved scope version, edit milestones, send, withdraw, history) and each milestone's invoice status.

**Portal**
- Project page gains **Contracts** (terms, milestones, Accept or Ask for changes) and **Invoices** (amount, due date, status, printable view, Pay).
- A client-level **Invoices** list across that client's linked projects.

### 7.14 Records

New tables in `V12`, all organization-scoped with RLS forced, following the existing patterns (composite organization keys, `version` columns, check constraints):

- `billing_settings` (one row per organization), `document_counters` (organization, kind, year, last number).
- `quotations`, `quotation_lines`, `proposals` (timeline and deliverables as JSON arrays).
- `contracts` (with `client_id`, number, copied seller and client details, terms, status, decision fields like `scope_versions`), `contract_milestones` (with `client_id`, invoice id).
- `invoices` (with `client_id`, number, copied details, totals, amount paid, status, cancel reason), `invoice_lines` (with `client_id`).
- `payments` (with `client_id`, append-only for `brain_app` apart from the void columns), `payment_orders` (with `client_id`).
- `clients` gains `billing_address` and `tax_id`.
- New functions listed in 7.11. New permission `MANAGE_COMMERCIAL`.
- New environment settings: `PAYMENTS_GATEWAY` (default `none`). The Razorpay key names are added with the Razorpay code later and documented in `.env.example` only.
- An ADR `0010-proposals-contracts-billing.md` records the two-module choice, numbering on send, the gateway switch and the portal rules for money.

## 8. Testing

- **Spring:** totals and rounding; quotation and proposal statuses, revise and one open proposal; contract rules (approved scope version, milestones sum, Owner sends, one open contract, stale decision `409`, comment required, team cannot decide); milestone to invoice (accepted contracts only, one live invoice per milestone, freed on cancel); invoice statuses, copied details unchanged after settings edits, cancel rules; numbering (sequence, no gaps from drafts, no duplicates under two sends at once, new year restarts); manual payments (not more than due, void by Owner, status follows); gateway `none` returns `503`; fake gateway flow end to end (order, confirm, idempotent repeat, wrong signature refused, wrong amount refused, webhook after confirm records nothing new, overpaid); isolation tests listed in 7.11; audit of every change; RLS on every new table; ArchUnit module rules.
- **Frontend:** quotation and proposal sections, contracts on the Client tab, Billing screens, printable pages, portal contracts and invoices, and the "not set up" Pay message.
- **Browser:** a new Part 11 "Proposals, contracts and billing (Phase 9 part B)" in `docs/testing/browser-acceptance.md`, placed before the current "Records" part (renumbered). Not marked passed until the developer runs it.

## 9. Left to the builder

- Exact request and response fields, page layout and list limits.
- Whether quotation and invoice lines share one table design or two.
- The print stylesheet.
- Dummy seed data for manual testing.
