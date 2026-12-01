# Phase 9 Part B: Proposals, Contracts and Billing Implementation Plan

> **For agentic workers:** REQUIRED SUB-SKILL: Use superpowers:subagent-driven-development (recommended) or superpowers:executing-plans to implement this plan task-by-task. Steps use checkbox (`- [ ]`) syntax for tracking.

**Goal:** Owners and Admins write quotations and proposals for opportunities, send contracts with payment milestones for clients to accept in the portal, issue numbered invoices, and record payments, either by hand or through an online payment gateway that stays switched off until Razorpay keys exist.

**Architecture:** Two new Spring modules. `commercial` owns quotations, proposals, contracts and milestones. `billing` owns billing settings, document numbering, invoices, payments, payment orders and the `PaymentGateway` switch. The portal module gains contract and invoice routes that call `commercial.api` and `billing.api` inside `PortalTx`. Clients read sent contracts, invoices and payments through `client_id` read policies. Portal decisions, payment orders and gateway payments go through narrow `SECURITY DEFINER` functions, as in `V11`.

**Tech Stack:** Java 17, Spring Boot 4.2, JdbcClient, Flyway, Testcontainers, PostgreSQL RLS; React, TypeScript, TanStack Query, Tailwind, Vitest.

**Spec:** `docs/superpowers/specs/2026-12-01-phase-9b-proposals-contracts-billing-design.md`

## Global Constraints

- Work in worktree `.claude/worktrees/vigorous-montalcini-51ccac` on branch `claude/vigorous-montalcini-51ccac`. Run `cd frontend && npm ci` once before frontend work (the main checkout's `node_modules` lacks `fflate`). Stop for developer review before every commit. Never read, print or commit `.env`. Never copy or commit `docs/product/`. Do not push.
- Dummy data only. Tests never call Supabase, Razorpay, GitHub, Jira or a model.
- Schema changes go only in `V12__proposals_contracts_billing.sql`, written to apply on top of `V11` in one go. Do not edit earlier migrations. Do not apply anything to Supabase.
- New modules `com.projectbrain.commercial` and `com.projectbrain.billing`. Add `"commercial"` and `"billing"` to `ArchitectureTest.MODULES`. Cross-module calls only through `api` packages. `portal` gets a new `portal/api` package for the scope version read.
- New permission `MANAGE_COMMERCIAL`, given to `OWNER` (all permissions) and `ADMIN` in `Role.java` and in `frontend/src/features/organizations/useOrganizations.ts`. Owner-only actions check `Role.OWNER` directly: send contract, withdraw contract, cancel invoice, void payment, edit billing settings.
- Portal refusals for anything the user cannot see are `404` "Not found.", the same for every case. Team routes under `/api/v1/organizations/{orgId}/...`, portal routes under `/api/v1/portal/clients/{clientId}/...`, webhook at `/api/v1/payments/webhooks/{gateway}`.
- Money: `numeric(14, 2)` in SQL, `BigDecimal` in Java, scale 2, `RoundingMode.HALF_UP`. Quantity `numeric(10, 2)` > 0. Unit price ≥ 0. Tax percent `numeric(5, 2)` 0–100. Currency three capital letters, default `INR`. JSON sends money as strings (`"1500.00"`).
- Statuses (exact): quotation `DRAFT`, `SENT`, `ACCEPTED`, `REJECTED`, `SUPERSEDED` (expired is worked out when read: `SENT` and `valid_until` < today in `Asia/Kolkata`); proposal `DRAFT`, `SENT`, `ACCEPTED`, `REJECTED`, `WITHDRAWN`, `SUPERSEDED`; contract `DRAFT`, `SENT`, `ACCEPTED`, `CHANGES_REQUESTED`, `WITHDRAWN`; invoice `DRAFT`, `SENT`, `PARTLY_PAID`, `PAID`, `CANCELLED`; payment method `BANK_TRANSFER`, `UPI`, `CASH`, `CHEQUE`, `OTHER`, `GATEWAY`; payment order `CREATED`, `PAID`, `FAILED`.
- Worked out when read, never stored: quotation `expired`, invoice `overdue` (`SENT` or `PARTLY_PAID` and `due_date` < today in `Asia/Kolkata`), invoice `overpaid` (`amount_paid` > `total`), invoice `amountDue` (`max(total - amount_paid, 0)`).
- Numbers: `QUO-<year>-<4 digits>` and `INV-<year>-<4 digits>`, given on send from `document_counters`, year of the issue date in `Asia/Kolkata`. Contracts are numbered 1, 2, 3 per project.
- Limits: titles 1–200 characters; line description 1–500; 1–100 lines per document; notes ≤10,000; scope summary 1–10,000; technical approach ≤20,000; each terms field ≤20,000 and required to send a contract; 1–50 deliverables of 1–300 characters; 0–30 timeline phases (name 1–200, note ≤1,000); 1–50 milestones, milestone "due when" note ≤200; reasons and comments 1–4,000; payment reference ≤100; billing address ≤1,000; tax id ≤50; payment instructions ≤4,000; payment terms 0–365 days, default 15.
- Messages (exact):
  - edit or delete a sent document `409` "Only drafts can be changed."
  - send a proposal without a quotation `422` "Add pricing before sending this proposal."
  - quotation of another opportunity `422` "Choose a quotation from this opportunity."
  - record the outcome of a quotation used by a sent proposal `409` "Record the outcome on the proposal that uses this quotation."
  - contract scope not approved `422` "Choose an approved scope version of this project."
  - contract on an unlinked project `409` "Link this project to a client first."
  - send a contract with a missing terms field `422` "Fill in ownership, confidentiality and payment terms."
  - contract without milestones `422` "Add at least one payment milestone."
  - withdraw a contract that is not sent `409` "Only a sent contract can be withdrawn."
  - changes without comment `422` "Say what needs to change."
  - stale contract decision `409` "This contract changed. Reload to see the latest version."
  - milestone of a contract that is not accepted `409` "The client has not accepted this contract yet."
  - milestone already invoiced `409` "This milestone already has an invoice."
  - cancel without reason, or void without reason `422` "Give a reason."
  - cancel with payments `409` "Void its payments before cancelling this invoice."
  - payment on an invoice that is not open `409` "This invoice is not open for payment."
  - payment above the amount due `422` "This is more than the amount due."
  - void a gateway payment `409` "Online payments cannot be voided."
  - gateway off `503` code `PAYMENTS_NOT_CONFIGURED` "Online payment is not set up yet."
  - signature check failed `422` "The payment could not be verified."
- Audit actions add: `BILLING_SETTINGS_UPDATED`, `QUOTATION_CREATED`, `QUOTATION_UPDATED`, `QUOTATION_DELETED`, `QUOTATION_SENT`, `QUOTATION_REVISED`, `QUOTATION_OUTCOME_RECORDED`, `PROPOSAL_CREATED`, `PROPOSAL_UPDATED`, `PROPOSAL_DELETED`, `PROPOSAL_SENT`, `PROPOSAL_REVISED`, `PROPOSAL_WITHDRAWN`, `PROPOSAL_OUTCOME_RECORDED`, `CONTRACT_CREATED`, `CONTRACT_UPDATED`, `CONTRACT_DELETED`, `CONTRACT_SENT`, `CONTRACT_WITHDRAWN`, `CONTRACT_ACCEPTED`, `CONTRACT_CHANGES_REQUESTED`, `INVOICE_CREATED`, `INVOICE_UPDATED`, `INVOICE_DELETED`, `INVOICE_SENT`, `INVOICE_CANCELLED`, `PAYMENT_RECORDED`, `PAYMENT_VOIDED`, `PAYMENT_ORDER_CREATED`, `GATEWAY_PAYMENT_RECORDED`. Portal actions carry `{"source": "PORTAL"}`, gateway payments `{"source": "GATEWAY"}`. Metadata may hold numbers, amounts, currency and status, and never terms, notes, comments, reasons, addresses, tax ids or gateway signatures.
- Gateway secrets come only from environment variables, are never logged and never reach the frontend. `payments.gateway` (env `PAYMENTS_GATEWAY`) defaults to `none`. Part B ships no Razorpay code.
- Every new route goes into `docs/api/openapi.yaml` in the task that adds it.
- Browser checks go into a new Part 11 of `docs/testing/browser-acceptance.md`, before "Records" (renumbered to Part 12). Never mark a step done.
- Plan choices for things the spec left open: quotation and invoice lines use two tables of the same shape, `quotation_lines` and `invoice_lines`; printable pages use one shared `@media print` stylesheet; portal writes use `SECURITY DEFINER` functions, so portal policies are read-only.

## Review Focus

1. Two invoices are sent at the same moment in one organization: they get consecutive numbers, never the same one, and a deleted draft never uses up a number. (Task 5.)
2. The Owner edits billing settings or the client's billing address after an invoice or contract was sent: the sent document still shows the old details, in the team view and in the portal. (Tasks 4, 5 and 7.)
3. A client pays online after the team recorded the same amount by hand: the gateway payment is still saved, the invoice stays `PAID` and shows `overpaid`, and repeating the confirm call or a webhook for the same payment adds nothing. (Task 8.)
4. A project is unlinked from its client after an invoice was sent: the portal stops listing that invoice and refuses a payment order for it with `404`, while the team still sees it. (Task 7.)
5. The Owner voids the only payment on a `PAID` invoice: the invoice goes back to `SENT` and shows the full amount due again, in the team list and in the portal. (Task 6.)

---

### Task 1: V12 schema and permission

**Files:**
- Create: `backend/src/main/resources/db/migration/V12__proposals_contracts_billing.sql`, `backend/src/test/java/com/projectbrain/CommercialBillingSchemaTest.java`
- Modify: `organization/api/Permission.java`, `organization/api/Role.java`, `backend/src/test/java/com/projectbrain/ArchitectureTest.java`, `frontend/src/features/organizations/useOrganizations.ts`

**Interfaces:**
- Follow `V11` for composite `(organization_id, id)` keys, `ENABLE` and `FORCE` RLS, the `organization_id = brain.current_org_id()` policy for `brain_app`, `version bigint` on editable rows, and `SET search_path = ''` on functions.
- `ALTER TABLE brain.clients ADD billing_address text, ADD tax_id text` with the length checks.
- `billing_settings(organization_id PK, legal_name, address, tax_id, payment_instructions, default_currency, default_tax_label, default_tax_percent, payment_terms_days, updated_by, updated_at, version)`. `default_tax_label` and `default_tax_percent` are both null or both set.
- `document_counters(organization_id, kind, year, last_number, PRIMARY KEY (organization_id, kind, year))`, `kind IN ('QUOTATION','INVOICE')`.
- `quotations(id, organization_id, opportunity_id, number text, title, currency, valid_until date, notes, tax_label, tax_percent, subtotal, tax_amount, total, status, revised_from_id, sent_at, sent_by, outcome_at, outcome_by, created_by, created_at, updated_at, version)`. Unique `(organization_id, number)`. `number IS NOT NULL` ⇔ status not `DRAFT`.
- `quotation_lines(id, organization_id, quotation_id, position int, description, quantity, unit_price, amount)`, unique `(organization_id, quotation_id, position)`.
- `proposals(id, organization_id, opportunity_id, quotation_id, title, scope_summary, deliverables jsonb, timeline jsonb, technical_approach, status, revised_from_id, sent_at, sent_by, outcome_at, outcome_by, created_by, created_at, updated_at, version)`. Partial unique: one `SENT` per opportunity. `deliverables` is an array of strings. `timeline` is an array of `{name, startsOn, endsOn, note}`.
- `contracts(id, organization_id, client_id, project_id, scope_version_id, proposal_id, number int, title, starts_on date, currency, ownership_terms, confidentiality_terms, payment_terms, total, seller jsonb, buyer jsonb, status, sent_at, sent_by, withdrawn_at, withdrawn_by, decided_by, decided_by_name, decided_at, decision_comment, created_by, created_at, updated_at, version)`. `number`, `seller` and `buyer` are null while `DRAFT` and set on send. Unique `(organization_id, project_id, number)`. Partial unique: one `SENT` per project. Decision checks as on `scope_versions`.
- `contract_milestones(id, organization_id, client_id, contract_id, position int, title, amount, due_on date, due_note, invoice_id)`. Unique `(organization_id, contract_id, position)`.
- `invoices(id, organization_id, client_id, project_id, contract_id, milestone_id, number text, currency, issue_date date, due_date date, notes, tax_label, tax_percent, subtotal, tax_amount, total, amount_paid default 0, seller jsonb, buyer jsonb, status, sent_at, sent_by, cancelled_at, cancelled_by, cancel_reason, created_by, created_at, updated_at, version)`. Unique `(organization_id, number)`. Partial unique `(organization_id, milestone_id) WHERE status <> 'CANCELLED' AND milestone_id IS NOT NULL`.
- `invoice_lines` like `quotation_lines`, plus `client_id`.
- `payments(id, organization_id, client_id, invoice_id, amount, method, received_on date, reference, note, recorded_by, gateway, gateway_order_id, gateway_payment_id, voided_at, voided_by, void_reason, created_at)`. Unique `(gateway, gateway_payment_id)`. `method = 'GATEWAY'` ⇔ `gateway_payment_id IS NOT NULL` ⇔ `recorded_by IS NULL`. Void columns all null or all set, and never set when `method = 'GATEWAY'`. `brain_app` gets `SELECT, INSERT` and `UPDATE (voided_at, voided_by, void_reason)` only.
- `payment_orders(id, organization_id, client_id, invoice_id, gateway, gateway_order_id, amount, currency, status, created_by, created_at, paid_at)`. Unique `(gateway, gateway_order_id)`.
- Portal read policies, `FOR SELECT TO brain_app`, all requiring `client_id = brain.current_client_id()` and `brain.portal_project_linked(client_id, project_id)` (through the parent for lines, milestones and payments): `contracts` and `contract_milestones` where the contract status is not `DRAFT`; `invoices` and `invoice_lines` where the invoice status is not `DRAFT`; `payments` where `voided_at IS NULL`. No portal policy on quotations, proposals, `payment_orders`, `billing_settings` or `document_counters`.
- `brain.current_gateway_order_id() RETURNS text` reading `app.current_gateway_order_id`, like `current_portal_invite_hash()`.
- `SECURITY DEFINER` functions, granted only to `brain_app`, each with `brain_migrator` policies limited to the rows it touches (see `V11` lines 302–346):
  - `brain.portal_decide_contract(p_contract uuid, p_number int, p_accept boolean, p_comment text) RETURNS text`: locks the row, re-checks client user, active client and project link, writes the decision with `decided_by_name` from `portal_contact_name`, audits `CONTRACT_ACCEPTED` or `CONTRACT_CHANGES_REQUESTED`. Returns `OK`, `NOT_FOUND` or `STALE` (not `SENT`, or the number differs).
  - `brain.portal_create_payment_order(p_invoice uuid, p_gateway text, p_gateway_order_id text, p_amount numeric) RETURNS uuid`: re-checks as above, invoice `SENT` or `PARTLY_PAID`, `p_amount = total - amount_paid`; inserts the order with `created_by = current_user_id()`; audits `PAYMENT_ORDER_CREATED`. Returns the order id, or null when refused.
  - `brain.record_gateway_payment(p_gateway text, p_gateway_payment_id text, p_amount numeric) RETURNS text`: finds the order by `p_gateway` and `brain.current_gateway_order_id()`. Returns `NOT_FOUND` if there is none, `DUPLICATE` if the payment id is already recorded, and `AMOUNT_MISMATCH` if `p_amount` differs from the order amount. Otherwise it inserts a `GATEWAY` payment, adds to `amount_paid`, sets the invoice status from the amount, marks the order `PAID`, audits `GATEWAY_PAYMENT_RECORDED` with `actor_id` set to the order's `created_by` and `{"source":"GATEWAY"}`, and returns `OK`. It records even when the invoice is already `PAID`. It does not use `current_user_id()`.

- [ ] **Step 1:** Write failing `CommercialBillingSchemaTest`. Test that RLS hides other organizations' rows in every new table. With only `app.current_client_id` and `app.current_user_id` set, `quotations`, `proposals`, `payment_orders`, `billing_settings` and draft contracts and invoices return zero rows. A client user reads its own sent invoice and its non-voided payments, and not another client's. A second `SENT` contract per project is refused. A second live invoice per milestone is refused, and allowed after the first is cancelled. `brain_app` cannot update `payments.amount` or delete payments. A gateway payment with void columns set is refused. `record_gateway_payment` returns `DUPLICATE` on a repeat and `AMOUNT_MISMATCH` on a wrong amount. Add the two modules to `ArchitectureTest.MODULES`.
- [ ] **Step 2:** Run `cd backend && ./mvnw -q test -Dtest=CommercialBillingSchemaTest`. Expected: FAIL.
- [ ] **Step 3:** Write the migration. Add `MANAGE_COMMERCIAL` to `Permission`, to `ADMIN` in `Role`, and to the frontend role map.
- [ ] **Step 4:** Run `./mvnw -q verify`. Expected: all pass, including every existing test.
- [ ] **Step 5:** Stop for developer review, then commit `feat: add proposals, contracts and billing schema`.

### Task 2: Billing settings, numbering, totals and client billing details

**Files:**
- Create in `backend/src/main/java/com/projectbrain/billing/`: `BillingSettingsController.java`, `BillingSettingsService.java`, `BillingSettingsStore.java`, `DocumentNumbersImpl.java`, `api/Money.java`, `api/DocumentNumbers.java`, `api/BillingParties.java`, `BillingPartiesImpl.java`
- Modify: `crm/ClientService.java`, `crm/ClientStore.java`, `crm/CrmViews.java`, `crm/api/ClientDirectory.java` and `crm/ClientDirectoryImpl.java` (billing fields), `docs/api/openapi.yaml`
- Test: `BillingSettingsApiTest.java`, `MoneyTest.java`, `DocumentNumbersTest.java`

**Interfaces:**
- `Money.Totals Money.totals(List<Money.Line> lines, BigDecimal taxPercent)`, where `record Line(BigDecimal quantity, BigDecimal unitPrice)` and `record Totals(List<BigDecimal> lineAmounts, BigDecimal subtotal, BigDecimal taxAmount, BigDecimal total)`. Line amount = quantity × unit price rounded half up to 2 places. Tax = subtotal × percent / 100 rounded half up. A null percent means no tax.
- `String DocumentNumbers.next(UUID orgId, DocumentKind kind, LocalDate issueDate)`, with `enum DocumentKind { QUOTATION, INVOICE }`. It must run inside the caller's transaction. It upserts the counter row, locks it with `SELECT ... FOR UPDATE`, increments it and returns `QUO-2026-0007` or `INV-2026-0007`.
- `BillingParties.Party seller(UUID orgId)` and `BillingParties.Party buyer(UUID orgId, UUID clientId)`, where `record Party(String name, String address, String taxId, String paymentInstructions)`. The buyer's payment instructions are null. With no settings row, the seller uses the organization name and nulls. The result is serialized into the documents' `seller` and `buyer` JSON.
- `ClientDirectory.ClientRef` gains `billingAddress` and `taxId`. Client create and update accept both.
- `GET /billing-settings` (`MANAGE_COMMERCIAL`, defaults when no row exists) and `PUT /billing-settings` (Owner only, `version` check). Audits `BILLING_SETTINGS_UPDATED`.

- [ ] **Step 1:** Write failing tests. `MoneyTest`: `2 × 333.335` gives line `666.67`; lines `100.00` and `0.01` at 18% give tax `18.00` and total `118.01`; no tax gives tax `0.00`. `DocumentNumbersTest`: first is `INV-2026-0001`, then `0002`; a 2027 issue date restarts at `0001`; quotations count apart from invoices; two threads in separate transactions get different numbers. `BillingSettingsApiTest`: Admin can read but gets `403` on update; Owner updates; a Member gets `403`; a tax label without a percent gives `422`; a stale version gives `409`; client billing fields save and show on the client.
- [ ] **Step 2:** Run `./mvnw -q test -Dtest='MoneyTest,DocumentNumbersTest,BillingSettingsApiTest'`. Expected: FAIL.
- [ ] **Step 3:** Implement.
- [ ] **Step 4:** Run `./mvnw -q verify`. Expected: all pass.
- [ ] **Step 5:** Stop for developer review, then commit `feat: add billing settings and document numbering`.

### Task 3: Quotations and proposals

**Files:**
- Create in `backend/src/main/java/com/projectbrain/commercial/`: `QuotationController.java`, `QuotationService.java`, `QuotationStore.java`, `ProposalController.java`, `ProposalService.java`, `ProposalStore.java`, `CommercialViews.java`
- Modify: `crm/api/ClientDirectory.java` and its implementation, adding `Optional<OpportunityRef> opportunity(UUID orgId, UUID opportunityId)` with `record OpportunityRef(UUID id, UUID leadId, UUID clientId, String title, String currency)`; `docs/api/openapi.yaml`
- Test: `QuotationApiTest.java`, `ProposalApiTest.java`

**Interfaces:**
- Consumes `Money.totals`, `DocumentNumbers.next`, `ClientDirectory.opportunity`, `AuditLog.record`.
- Routes (all `MANAGE_COMMERCIAL`): `GET /quotations?opportunityId=`, `POST /quotations {opportunityId, title, currency, validUntil, notes, taxLabel, taxPercent, lines[{description, quantity, unitPrice}]}`, `GET|PUT|DELETE /quotations/{id}`, `POST /quotations/{id}/send`, `POST /quotations/{id}/revise` (returns the new draft), `POST /quotations/{id}/record-outcome {outcome: "ACCEPTED"|"REJECTED"}`. A new quotation's tax defaults to the billing settings default. Proposals are the same: body `{opportunityId, quotationId, title, scopeSummary, deliverables[], timeline[], technicalApproach}`, plus `POST /proposals/{id}/withdraw`.
- Views include `expired` for quotations and the full quotation inside a proposal's detail, for the print page.
- Proposal send: if its quotation is `DRAFT`, send it in the same transaction. Proposal outcome: set the same outcome on its quotation when that quotation is `SENT`.
- Revise: copies every field and line into a new `DRAFT` with `revised_from_id`, and sets the old one to `SUPERSEDED`. Only allowed from `SENT`.

- [ ] **Step 1:** Write failing tests. Totals are stored as `Money` works them out. Draft edit works, and a sent edit or delete gives `409` "Only drafts can be changed.". Send gives the number `QUO-2026-0001`. A deleted draft does not use up a number. Revise supersedes the old one. A past `validUntil` shows `expired: true`. A Member gets `403`. Proposal: sending without a quotation gives `422`; a quotation from another opportunity gives `422`; sending also sends the draft quotation; a second sent proposal on one opportunity gives `409`; accepting the proposal also accepts its quotation; recording the quotation's outcome directly while a sent proposal uses it gives `409`; accepting does not change the opportunity stage. Every change is audited.
- [ ] **Step 2:** Run `./mvnw -q test -Dtest='QuotationApiTest,ProposalApiTest'`. Expected: FAIL.
- [ ] **Step 3:** Implement.
- [ ] **Step 4:** Run `./mvnw -q verify`. Expected: all pass.
- [ ] **Step 5:** Stop for developer review, then commit `feat: add quotations and proposals`.

### Task 4: Contracts and milestones (team side)

**Files:**
- Create in `commercial/`: `ContractController.java`, `ContractService.java`, `ContractStore.java`, `CommercialContractsImpl.java`, `commercial/api/CommercialContracts.java`
- Create in `portal/`: `portal/api/ScopeVersions.java`, `ScopeVersionsImpl.java`
- Modify: `docs/api/openapi.yaml`
- Test: `ContractApiTest.java`

**Interfaces:**
- `Optional<ScopeVersionRef> ScopeVersions.find(UUID orgId, UUID scopeVersionId)`, with `record ScopeVersionRef(UUID id, UUID projectId, int number, String status)`.
- Consumes `ClientDirectory.clientOfProject`, `BillingParties.seller/buyer`, `AuditLog.record`.
- Routes: `GET /contracts?projectId=|clientId=` and `GET /contracts/{id}` (`MANAGE_COMMERCIAL`); `POST /contracts {projectId, scopeVersionId, proposalId, title, startsOn, currency, ownershipTerms, confidentialityTerms, paymentTerms, milestones[{title, amount, dueOn, dueNote}]}` and `PUT|DELETE /contracts/{id}` (`MANAGE_COMMERCIAL`, draft only; milestones are replaced as a whole on `PUT`; `total` = sum of the amounts); `POST /contracts/{id}/send` and `POST /contracts/{id}/withdraw` (Owner only).
- Send: the project must be linked to an active client; the scope version must be `APPROVED` and of this project; all three terms must be set; there must be at least one milestone. It numbers the contract next per project, copies `seller` and `buyer`, sets `client_id` to the project's client, and sets `SENT`. Audits `CONTRACT_SENT` with `{number, total, currency}`. The response includes `hasPortalAccess`, as for scope versions.
- `CommercialContracts` (for `billing` and `portal`):
  - `Optional<MilestoneRef> milestone(UUID orgId, UUID contractId, UUID milestoneId)`, with `record MilestoneRef(UUID id, UUID contractId, UUID clientId, UUID projectId, String contractStatus, String title, BigDecimal amount, String currency, UUID invoiceId)`
  - `void setMilestoneInvoice(UUID orgId, UUID milestoneId, UUID invoiceIdOrNull)`
  - `List<PortalContractView> portalContracts(UUID projectIdOrNull)` and `Optional<PortalContractView> portalContract(UUID contractId)`. These only read rows the portal policy shows, so they are safe inside `PortalTx`.
  - `String decide(UUID contractId, int number, boolean accept, String comment)`, which calls `brain.portal_decide_contract` and returns its result.

- [ ] **Step 1:** Write failing tests. A draft with milestones has `total` equal to their sum. An Admin's send gives `403`, and the Owner's send works. An unlinked project gives `409`. A scope version that is `CHANGES_REQUESTED` or from another project gives `422`. A missing terms field gives `422`. No milestones gives `422`. Contract numbers run 1 then 2 per project. A second sent contract on the project gives `409`. The `seller` and `buyer` copies stay unchanged after the settings and client address are edited. Withdrawing a draft or accepted contract gives `409`. An Admin's withdraw gives `403`. Everything is audited.
- [ ] **Step 2:** Run `./mvnw -q test -Dtest=ContractApiTest`. Expected: FAIL.
- [ ] **Step 3:** Implement.
- [ ] **Step 4:** Run `./mvnw -q verify`. Expected: all pass.
- [ ] **Step 5:** Stop for developer review, then commit `feat: add contracts with payment milestones`.

### Task 5: Invoices

**Files:**
- Create in `billing/`: `InvoiceController.java`, `InvoiceService.java`, `InvoiceStore.java`, `BillingViews.java`
- Modify: `docs/api/openapi.yaml`
- Test: `InvoiceApiTest.java`

**Interfaces:**
- Consumes `Money.totals`, `DocumentNumbers.next`, `BillingParties`, `CommercialContracts.milestone` and `setMilestoneInvoice`, `ClientDirectory.clientOfProject`, `AuditLog.record`.
- Routes (`MANAGE_COMMERCIAL` unless noted): `GET /invoices?clientId=&projectId=&status=&overdue=`; `POST /invoices {projectId, currency, dueDate, notes, taxLabel, taxPercent, lines[]}`; `POST /contracts/{contractId}/milestones/{milestoneId}/invoice` creates a draft with one line (`title`, quantity 1, `amount`), the contract currency, the default tax, and due date today plus the payment terms; `GET|PUT|DELETE /invoices/{id}` (draft only for changes; deleting a milestone invoice clears the milestone); `POST /invoices/{id}/send`; `POST /invoices/{id}/cancel {reason}` (Owner only).
- Send: the project must still be linked to the client. It sets `issue_date` to today in `Asia/Kolkata`, gives the number, copies `seller` and `buyer`, and sets `SENT`.
- Cancel: refused when any payment with `voided_at IS NULL` exists. It clears the milestone's `invoice_id`.
- Views carry `amountDue`, `overdue`, `overpaid` and payments (voided ones marked).
- `billing/api/BillingTotals.java`, for part C: `ProjectRevenue projectRevenue(UUID orgId, UUID projectId)`, with `record ProjectRevenue(String currency, BigDecimal invoicedSubtotal, BigDecimal invoicedTotal, BigDecimal received)`, counting non-draft, non-cancelled invoices. One currency per project is assumed. If there is more than one, it returns the most used currency's numbers. *(Part C will refine this.)*

- [ ] **Step 1:** Write failing tests. A manual draft's totals are correct. A milestone invoice works only on an accepted contract (else `409`), and a second one gives `409` "This milestone already has an invoice.". Sending gives `INV-2026-0001` and `issue_date` set. Two invoices sent in parallel get different numbers. A deleted draft does not use up a number. The copied details stay unchanged after a settings edit. Sending on an unlinked project gives `409`. An Admin's cancel gives `403`. Cancelling with a live payment gives `409`. Cancelling frees the milestone for a new invoice. A past due date shows `overdue: true`. `projectRevenue` sums correctly and ignores drafts and cancelled invoices. Everything is audited.
- [ ] **Step 2:** Run `./mvnw -q test -Dtest=InvoiceApiTest`. Expected: FAIL.
- [ ] **Step 3:** Implement.
- [ ] **Step 4:** Run `./mvnw -q verify`. Expected: all pass.
- [ ] **Step 5:** Stop for developer review, then commit `feat: add invoices`.

### Task 6: Manual payments and voids

**Files:**
- Create in `billing/`: `PaymentController.java`, `PaymentService.java`, `PaymentStore.java`
- Modify: `docs/api/openapi.yaml`
- Test: `PaymentApiTest.java`

**Interfaces:**
- `POST /invoices/{id}/payments {amount, method, receivedOn, reference, note}` (`MANAGE_COMMERCIAL`; `method` cannot be `GATEWAY`). `POST /payments/{paymentId}/void {reason}` (Owner only).
- Both lock the invoice row (`FOR UPDATE`), change `amount_paid`, and set the status from it in the same transaction: 0 gives `SENT`, below the total gives `PARTLY_PAID`, and the total or more gives `PAID`.

- [ ] **Step 1:** Write failing tests. A part payment gives `PARTLY_PAID`. The rest gives `PAID`. A payment on a draft, paid or cancelled invoice gives `409`. Above the amount due gives `422`. `method: "GATEWAY"` gives `422`. A void without a reason gives `422`. An Admin's void gives `403`. Voiding the only payment on a `PAID` invoice gives `SENT` with the full amount due. Voiding a gateway payment (inserted directly in the test) gives `409`. Two payments at once that together exceed the amount due: one saves, the other gives `422`. Everything is audited.
- [ ] **Step 2:** Run `./mvnw -q test -Dtest=PaymentApiTest`. Expected: FAIL.
- [ ] **Step 3:** Implement.
- [ ] **Step 4:** Run `./mvnw -q verify`. Expected: all pass.
- [ ] **Step 5:** Stop for developer review, then commit `feat: record and void manual payments`.

### Task 7: Portal contracts and invoices, and client decisions

**Files:**
- Create in `portal/`: `PortalCommercialController.java`
- Create in `billing/`: `billing/api/PortalBilling.java`, `PortalBillingImpl.java`
- Modify: `portal/ReleaseAcceptanceController.java` (its client decisions route gains contract decisions), `frontend/src/features/portalTeam/ClientDecisionsSection.tsx`, `docs/api/openapi.yaml`
- Test: `PortalCommercialApiTest.java`, `PortalBillingIsolationTest.java`

**Interfaces:**
- `List<PortalInvoiceView> PortalBilling.invoices(UUID projectIdOrNull)` and `Optional<PortalInvoiceView> invoice(UUID invoiceId)`. These read only through the portal policies, and the views include lines, non-voided payments, `amountDue` and `overdue`, but not `overpaid`, internal notes, cancel reasons or who recorded payments.
- Portal routes inside `PortalTx.inClient`: `GET /contracts?projectId=`, `GET /contracts/{id}`, `POST /contracts/{id}/decision {decision: "ACCEPT"|"REQUEST_CHANGES", number, comment}` (`NOT_FOUND` gives `404`, `STALE` gives `409`, no comment for changes gives `422`), `GET /invoices?projectId=`, `GET /invoices/{id}`.
- Client decisions (My reviews, `MANAGE_CRM`, last 30 days) add contracts with `CHANGES_REQUESTED`, with project, number and comment.

- [ ] **Step 1:** Write failing tests. `PortalBillingIsolationTest`: client A's user gets `404` for client B's contract and invoice. Drafts are not listed and their ids give `404`. A voided payment is hidden. An unlinked project's invoices disappear and give `404`. A revoked user gets `404`. A team member who is not a client user gets `404`. Inside `PortalTx`, raw selects on `quotations`, `proposals`, `payment_orders` and `billing_settings` return zero rows. `PortalCommercialApiTest`: the contract accepts with `decided_by_name` set. Changes without a comment give `422`. A stale number gives `409`. Two decisions at once: one saves, the other gives `409`. A team route cannot decide. The invoice view shows `amountDue`. Client decisions list a changes request. Audit carries `source: PORTAL`.
- [ ] **Step 2:** Run `./mvnw -q test -Dtest='PortalCommercialApiTest,PortalBillingIsolationTest'`. Expected: FAIL.
- [ ] **Step 3:** Implement.
- [ ] **Step 4:** Run `./mvnw -q verify`. Expected: all pass.
- [ ] **Step 5:** Stop for developer review, then commit `feat: show contracts and invoices in the client portal`.

### Task 8: Payment gateway switch, payment orders and webhook

**Files:**
- Create in `billing/`: `PaymentGateway.java`, `NoPaymentGateway.java`, `PaymentGatewayConfig.java`, `GatewayPaymentService.java`, `GatewayTx.java`, `PaymentWebhookController.java`, `WebhookSecurityConfig.java`, `PaymentGatewayController.java`
- Modify: `billing/api/PortalBilling.java` (order and confirm), `portal/PortalCommercialController.java`, `portal/ReleaseAcceptanceController.java` (client decisions gain online payments), `frontend/src/features/portalTeam/ClientDecisionsSection.tsx`, `backend/src/main/resources/application.properties` (`payments.gateway=${PAYMENTS_GATEWAY:none}`), `.env.example` (`PAYMENTS_GATEWAY=none` only), `docs/api/openapi.yaml`
- Test: `backend/src/test/java/com/projectbrain/FakePaymentGateway.java`, `GatewayPaymentApiTest.java`

**Interfaces:**
- `PaymentGateway`:
  - `String name()`
  - `boolean configured()`
  - `CreatedOrder createOrder(UUID invoiceId, BigDecimal amount, String currency)`, with `record CreatedOrder(String gatewayOrderId, String publicKeyId)`
  - `boolean verifyCheckout(String gatewayOrderId, String gatewayPaymentId, String signature)`
  - `Optional<WebhookPayment> parseWebhook(byte[] body, Map<String,String> headers)`, with `record WebhookPayment(String gatewayOrderId, String gatewayPaymentId, BigDecimal amount)`. It returns empty when the signature is bad or the event is not a captured payment.
- `NoPaymentGateway`: `name()` is `"none"` and `configured()` is false. The other methods throw `IllegalStateException`. `PaymentGatewayConfig` picks the bean by `payments.gateway`. Any value without an implementation fails at startup with a clear message.
- `GET /payment-gateway` (`MANAGE_COMMERCIAL`) returns `{configured, name}`.
- Portal: `POST /invoices/{id}/payment-orders`. When not configured it returns `503 PAYMENTS_NOT_CONFIGURED`. Otherwise it calls `createOrder` for the amount due, then `brain.portal_create_payment_order`, and returns `{orderId, gatewayOrderId, publicKeyId, amount, currency}`. A null result gives `404`.
- `POST /invoices/{id}/payment-orders/{orderId}/confirm {gatewayPaymentId, signature}`. A failed `verifyCheckout` gives `422`. Otherwise it reads the order's amount and runs `GatewayTx` with that gateway order id, calling `record_gateway_payment`. `OK` and `DUPLICATE` both return the invoice view (`200`). `AMOUNT_MISMATCH` gives `422`.
- `GatewayTx.withOrder(String gatewayOrderId, Supplier<T>)`: one transaction. It sets `app.current_user_id = ''`, `app.current_org_id = ''`, `app.current_client_id = ''` and `app.current_gateway_order_id`. It is package-private.
- `POST /api/v1/payments/webhooks/{gateway}`: allowed without sign-in by `WebhookSecurityConfig`, a separate filter chain for that path only, following `delivery/WorkerSecurityConfig.java`. If `{gateway}` is not the configured, set-up gateway, it returns `404`. If `parseWebhook` is empty, it returns `400`. Otherwise it runs `record_gateway_payment` in `GatewayTx` and returns `200` for `OK`, `DUPLICATE` and `NOT_FOUND`, so the gateway stops retrying. It logs only the result code, never the body or headers.
- `FakePaymentGateway` is a test bean with name `fake`. It returns the order `order_<n>`, and its signature is valid when it equals `"ok:" + orderId + ":" + paymentId`. Its webhook body is JSON `{orderId, paymentId, amount}` with header `X-Fake-Signature: ok`.

- [ ] **Step 1:** Write failing `GatewayPaymentApiTest`. With `none`: the order route gives `503 PAYMENTS_NOT_CONFIGURED`, the webhook gives `404`, and `/payment-gateway` shows `configured: false`. With `fake`: an order is for the amount due. The confirm records the payment and marks the invoice `PAID`. Repeating the confirm adds nothing. A wrong signature gives `422`. A webhook after the confirm adds nothing. A webhook alone records the payment. A webhook with a bad signature gives `400`. An order for another client's invoice gives `404`. An order on a cancelled invoice gives `404`. A manual payment between the order and the confirm leaves the invoice `PAID` and `overpaid`. The audit actor is the client user, with `source: GATEWAY`. Client decisions list the online payment. No log line contains the signature (check with a captured log appender).
- [ ] **Step 2:** Run `./mvnw -q test -Dtest=GatewayPaymentApiTest`. Expected: FAIL.
- [ ] **Step 3:** Implement.
- [ ] **Step 4:** Run `./mvnw -q verify`. Expected: all pass.
- [ ] **Step 5:** Stop for developer review, then commit `feat: add the payment gateway switch and online payment endpoints`.

### Task 9: Screens: quotations, proposals and printable pages

**Files:**
- Create in `frontend/src/features/commercial/`: `useCommercial.ts`, `QuotationSection.tsx`, `QuotationForm.tsx`, `ProposalSection.tsx`, `ProposalForm.tsx`, `QuotationPrint.tsx`, `ProposalPrint.tsx`, `Commercial.test.tsx`
- Create: `frontend/src/components/print.css` (shared `@media print` rules: hide navigation, A4 margins)
- Modify: `features/crm/LeadDetail.tsx` and `features/crm/ClientDetail.tsx` (the opportunity rows open the Quotations and Proposals sections when `MANAGE_COMMERCIAL`), `AppRoutes.tsx` (`print/quotations/:id`, `print/proposals/:id`), `frontend/src/api/schema.d.ts` (regenerate)

**Interfaces:**
- `useCommercial` hooks wrap Task 3's routes. Money is shown with `Intl.NumberFormat('en-IN', {style: 'currency', currency})`.
- The forms work out totals live with the same rule as `Money` (half up, 2 places) for display only. The saved numbers come from the server.

- [ ] **Step 1:** Write failing `Commercial.test.tsx`. Adding two lines shows the right subtotal, tax and total. Send shows the number. A sent quotation has no Edit button. Expired shows a badge. A proposal without pricing shows the `422` message. Revise opens the new draft. The print page shows seller details and lines. Users without `MANAGE_COMMERCIAL` see no sections.
- [ ] **Step 2:** Run `cd frontend && npm test -- --run Commercial`. Expected: FAIL.
- [ ] **Step 3:** Implement.
- [ ] **Step 4:** Run `npm test -- --run && npm run lint && npm run build`. Expected: all pass.
- [ ] **Step 5:** Stop for developer review, then commit `feat: add quotation and proposal screens`.

### Task 10: Screens: billing, contracts and client billing details

**Files:**
- Create in `frontend/src/features/billing/`: `useBilling.ts`, `InvoicesPage.tsx`, `InvoiceDetail.tsx`, `InvoiceForm.tsx`, `RecordPaymentDialog.tsx`, `BillingSettingsPage.tsx`, `InvoicePrint.tsx`, `Billing.test.tsx`
- Create in `frontend/src/features/portalTeam/`: `ContractList.tsx`, `ContractForm.tsx`, `Contracts.test.tsx`
- Modify: `AppRoutes.tsx` (`billing/invoices`, `billing/invoices/:invoiceId`, `billing/settings`, `print/invoices/:id`), `components/AppLayout.tsx` (Billing link when `MANAGE_COMMERCIAL`), `features/portalTeam/ProjectClientPage.tsx` (Contracts section), `features/crm/ClientDetail.tsx` (billing address, tax id, contracts and invoices), `features/portalTeam/ClientDecisionsSection.tsx` (new decision kinds)

**Interfaces:**
- The invoice list has filters (client, project, status, overdue) and badges for Overdue and Overpaid. The detail page shows payments, with voided ones struck through, and Owner-only Cancel and Void buttons.
- The contract form chooses from the project's approved scope versions and edits milestones in a table with a running total. Send and Withdraw show only to the Owner. Each accepted milestone shows "Create invoice" or its invoice's number and status.
- The settings page shows billing settings (read-only for Admin) and "Online payment: not set up" from `/payment-gateway`.

- [ ] **Step 1:** Write failing tests. `Billing.test.tsx`: the list filters by overdue. Recording more than the amount due shows the `422` message. An Owner sees Void and an Admin does not. Cancelling shows the reason box. Settings are read-only for an Admin. The print page shows the number and copied buyer. `Contracts.test.tsx`: the milestone total updates. Send is hidden for an Admin. Create invoice appears only on accepted contracts and then shows the invoice number. Contract changes requested show on My reviews.
- [ ] **Step 2:** Run `npm test -- --run Billing Contracts`. Expected: FAIL.
- [ ] **Step 3:** Implement.
- [ ] **Step 4:** Run `npm test -- --run && npm run lint && npm run build`. Expected: all pass.
- [ ] **Step 5:** Stop for developer review, then commit `feat: add billing and contract screens`.

### Task 11: Screens: portal contracts, invoices and Pay

**Files:**
- Create in `frontend/src/features/portal/`: `PortalContracts.tsx`, `ContractDecision.tsx`, `PortalInvoices.tsx`, `PortalInvoiceDetail.tsx`, `PayButton.tsx`, `PortalBilling.test.tsx`
- Modify: `features/portal/usePortal.ts`, `PortalProject.tsx` (Contracts and Invoices sections), `PortalHome.tsx` (Invoices link), `AppRoutes.tsx` (`/portal/clients/:clientId/invoices`, `/portal/clients/:clientId/invoices/:invoiceId`)

**Interfaces:**
- `PayButton` calls the order route. On `503 PAYMENTS_NOT_CONFIGURED` it shows exactly "Online payment is not set up yet. Please use the payment instructions on the invoice." On success it calls `window.PaymentCheckout?.open(order)`, a hook that does not exist yet. Part B only shows "Opening payment…" and leaves a `TODO(razorpay)` comment. The Razorpay script is not loaded in part B.
- The invoice detail page doubles as the printable view and shows the seller's payment instructions.

- [ ] **Step 1:** Write failing tests. A contract accept sends the number. Asking for changes needs a comment. A stale `409` shows the reload message. The invoice list shows the amount due and Overdue. Pay with `503` shows the exact message. A paid invoice has no Pay button.
- [ ] **Step 2:** Run `npm test -- --run PortalBilling`. Expected: FAIL.
- [ ] **Step 3:** Implement.
- [ ] **Step 4:** Run `npm test -- --run && npm run lint && npm run build`. Expected: all pass.
- [ ] **Step 5:** Stop for developer review, then commit `feat: add contracts and invoices to the client portal`.

### Task 12: Records and acceptance

**Files:**
- Create: `docs/decisions/0010-proposals-contracts-billing.md`
- Modify: `docs/status.md`, `docs/testing/browser-acceptance.md`, `docs/api/openapi.yaml` (check only)

**Interfaces:**
- ADR 0010 covers:
  - the two modules and why one module and frozen copies were rejected
  - numbering on send with a locked counter
  - copied seller and buyer details
  - before-tax milestones
  - read-only portal policies plus the three `SECURITY DEFINER` functions
  - the gateway switch (`none` now, Razorpay later; secrets only in Spring; webhook needs a hosted address)
  - the gateway audit actor
  - consequences: no refunds or GST yet; part C reads `BillingTotals`
- New browser Part 11, before "Records":
  1. Fill billing settings.
  2. Add a client billing address.
  3. Write a quotation and a proposal on an opportunity, send, print, record accepted.
  4. Create a contract from an approved scope version with two milestones, send as Owner.
  5. Accept it in the portal (second browser profile).
  6. Create an invoice from milestone 1, send, see it in the portal, press Pay and see the "not set up" message.
  7. Record a part payment and then the rest.
  8. Void one payment and see the status go back.
  9. Cancel a fresh unpaid invoice.
  10. Ask for changes on a second contract and see it on My reviews.

  Add the new audit actions to the Records step. No step is marked passed.
- `docs/status.md`: Phase 9 part B built, test counts from the final full run, `V12` not applied, Razorpay not connected, part C not started, known gaps (no GST, refunds or PDFs; webhook needs hosting).

- [ ] **Step 1:** Run the full suites: `cd backend && ./mvnw -q verify`, `cd frontend && npm test -- --run && npm run lint && npm run build`. Expected: all pass. Record the counts.
- [ ] **Step 2:** Write the ADR, browser Part and status update with those counts.
- [ ] **Step 3:** Check `git diff origin/main --stat` and grep the diff for keys, `.env`, `docs/product/`, `rzp_` and personal email. Expected: none.
- [ ] **Step 4:** Stop for developer review, then commit `docs: add Phase 9 part B records`.
