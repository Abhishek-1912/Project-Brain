# ADR 0010: Proposals, Contracts and Billing

Status: Accepted for dummy data only
Date: 2026-12-02
Builds on: ADR 0001 to ADR 0009, `docs/superpowers/specs/2026-12-01-phase-9b-proposals-contracts-billing-design.md`

## Context

After part A the developer had leads, clients, scope approval and a client portal, but no way to put a price in front of a client, agree terms, bill for the work or see what had been paid. That happened in documents and spreadsheets outside Project Brain. The developer wants clients to pay in the portal through Razorpay, but has no Razorpay account or keys yet.

## Decision

**Two modules**

- `commercial` holds quotations, proposals, contracts and payment milestones. `billing` holds billing settings, document numbering, invoices, payments, payment orders and the payment gateway switch.
- They talk only through `api` packages: `billing` reads milestones through `commercial.api.CommercialContracts`, and the portal reads both through `commercial.api.PortalContracts` and `billing.api.PortalBilling`. Part C reads revenue through `billing.api.BillingTotals`.

**Sent documents never change**

- Quotations, contracts and invoices are drafts until sent. Sending numbers and freezes them and copies the seller and client details into the document, so later edits to billing settings or a client's address never change a sent document.
- A mistake means cancelling or withdrawing and issuing a new one. A sent invoice with a live payment cannot be cancelled; the Owner voids a wrong manual payment first. An invoice paid online can never be cancelled, because refunds are out of scope.

**Numbering**

- Quotations and invoices are numbered `QUO-year-0001` and `INV-year-0001` when sent, from a counter row locked with `SELECT ... FOR UPDATE`. Drafts have no number, so deleting one leaves no gap, and two sends at once cannot get the same number. A unique constraint backs this up. The year is the issue date's year in `Asia/Kolkata`. Contracts are numbered 1, 2, 3 per project.

**Money**

- `numeric(14, 2)` in the database and `BigDecimal` in Java, never floating point. Each line and the tax round half up to 2 places; stored totals never drift. The API sends money as strings. Unit prices have at most 2 decimals.
- Milestone amounts and a contract's total are before tax. The invoice adds tax.

**Who can do what**

- `MANAGE_COMMERCIAL` (Owner and Admin) covers drafting, sending invoices and recording payments. A second permission, `APPROVE_COMMERCIAL` (Owner only), covers sending or withdrawing a contract, cancelling an invoice, voiding a payment and editing billing settings. Members and Viewers see none of part B.
- Client decisions (accepting a contract or asking for changes) are made only by the client's portal users. There is no team or Owner fallback.

**Portal isolation**

- Contracts, milestones, invoices, invoice lines and payments carry `client_id`. Read policies for `brain_app` require `client_id = brain.current_client_id()` and `brain.portal_project_linked(...)`, hide drafts, and hide voided payments. Quotations, proposals, payment orders and billing settings have no portal policy.
- Portal writes go only through `SECURITY DEFINER` functions running as `brain_migrator`, each with `brain_migrator` policies limited to the rows it touches: `portal_decide_contract` (checks the contract number the contact saw, `STALE` otherwise), `portal_create_payment_order` (the amount must equal the amount due) and `record_gateway_payment`.
- The portal view of an invoice leaves out payment notes, who recorded a payment, cancel reasons and overpayment.

**The payment gateway switch**

- A `PaymentGateway` interface has `createOrder`, `verifyCheckout` and `parseWebhook`. `payments.gateway` (env `PAYMENTS_GATEWAY`, default `none`) chooses the implementation; an unknown name stops the app at startup. Part B ships only `none`, so online payment is off: the order route returns `503` with code `PAYMENTS_NOT_CONFIGURED`, the webhook returns `404`, and the portal says "Online payment is not set up yet." Manual payments work from day one.
- A Razorpay implementation is added later as one new class. Secrets stay in Spring's environment and never reach the frontend, the repository or a log.
- A gateway payment is recorded by `record_gateway_payment` inside a `GatewayTx` that sets no user, organization or client, only `app.current_gateway_order_id`, so the function sees that one order, its invoice and its payments. The checkout confirm step and the webhook use the same function and are idempotent on the gateway payment id.
- A payment that arrives after the invoice was already paid by hand is still recorded, because the money did move. The invoice shows Overpaid so the team can refund by hand.
- `audit_events.actor_id` must name a profile, so a gateway payment is audited with the client user who started the payment order as the actor, marked `source: GATEWAY`. No system profile and no change to the audit table.

## Consequences

- Part B adds `V12` and does not edit any earlier table's policy.
- Each new thing the portal shows needs a deliberate read path; invoices and contracts followed the part A pattern.
- There is no GST handling (one optional tax line), no refunds or credit notes, no PDFs (a print page and the browser's Save as PDF), no email and no e-signature. The Razorpay webhook needs a public address, so it only works once there is a hosted environment.
- Profitability and reporting are part C.

## Alternatives rejected

- **One `commercial` module for everything:** documents, money and gateway code in one place, and part C would depend on all of it.
- **The portal reads frozen copies of invoices:** payments change an invoice's status after sending, so the copy would need syncing and money state would live in two places.
