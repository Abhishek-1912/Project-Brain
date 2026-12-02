# Phase 9 Part C: Project Profitability and Reporting Implementation Plan

> **For agentic workers:** REQUIRED SUB-SKILL: Use superpowers:subagent-driven-development (recommended) or superpowers:executing-plans to implement this plan task-by-task. Steps use checkbox (`- [ ]`) syntax for tracking.

**Goal:** Owners and Admins record project costs and estimates, set one exchange rate, and read reports that rank projects by gross margin, show each project's estimated against actual cost, and show the last 12 months.

**Architecture:** A new Spring module `profitability` owns cost entries, estimates, the exchange rate and every report query. Reports are calculated live when opened: revenue from new reads on `billing.api`, AI cost in dollars from a new `agent.api.AiCosts`, names from `project.api` and `crm.api`. No summaries are stored. New tables have no portal policy, so clients see nothing.

**Tech Stack:** Java 17, Spring Boot 4.2, JdbcClient, Flyway, Testcontainers, PostgreSQL RLS; React, TypeScript, TanStack Query, Tailwind, Vitest.

**Spec:** `docs/superpowers/specs/2026-12-02-phase-9c-profitability-reporting-design.md`

## Global Constraints

- Work in worktree `.claude/worktrees/vigorous-montalcini-51ccac` on branch `claude/phase-9c-design`. `frontend/node_modules` is already installed here. Commit each task when its tests pass (the developer approved this for part B and part C); do not push. Never read, print or commit `.env`. Never copy or commit `docs/product/`.
- Dummy data only. Tests never call Supabase, a payment gateway, GitHub, Jira or a model.
- Schema changes go only in `V13__project_profitability.sql`, written to apply on top of `V12`. Do not edit earlier migrations. Do not apply anything to Supabase.
- New module `com.projectbrain.profitability`. Add `"profitability"` to `ArchitectureTest.MODULES`. Cross-module calls only through `api` packages.
- No new permission. Reading reports, cost entries and estimates, and writing cost entries and estimates: `Permission.MANAGE_COMMERCIAL` (Owner and Admin). Setting the exchange rate: `Permission.APPROVE_COMMERCIAL` (Owner). Members and Viewers get `403` on every part C route. New tables have **no** portal policy.
- Routes under `/api/v1/organizations/{orgId}`. A project or cost entry that is not in the organization is `404` "Not found."
- Money: `numeric(14, 2)` and `BigDecimal`, rounded half up to 2 places with `Money.round`, bounded with `Money.requireInRange` (a `422` "This amount is too large."), sent as strings with 2 decimals (reuse `BillingText.money`'s rule in the new module). The exchange rate is `numeric(10, 4)`, more than 0 and at most 10,000, sent as a string with 4 decimals.
- Months are calendar months in `Asia/Kolkata`, everywhere in part C, including AI cost. A month is sent as `YYYY-MM`.
- Cost kinds: `DEVELOPER`, `INFRASTRUCTURE`, `OTHER`. Project status for "active": `ACTIVE`.
- Limits: cost entry note 1–200 characters; hours more than 0 up to 9,999.99 (2 decimals); hourly rate 0 or more up to 999,999.99 (2 decimals); at most 500 cost entries listed per project; estimates 0 or more.
- Messages (exact): hours without a rate or the reverse `422` "Give both hours and an hourly rate."; hours and rate on a kind other than developer `422` "Hours and rate are for developer time."; hours and rate together with an amount `422` "Give hours and a rate, or an amount, not both."; no amount and no hours and rate `422` "Give an amount, or hours and a rate."; exchange rate out of range `422` "Give a rate above 0 and up to 10,000."
- Margin-unavailable reasons (sent as the code, shown as the text): `NO_RATE` "Set the exchange rate to include AI cost."; `NOT_INR` "Revenue is in <currency>. Margin needs rupees."; `MIXED_CURRENCY` "Invoices in more than one currency. Margin needs one."
- Audit actions add: `COST_ENTRY_CREATED`, `COST_ENTRY_UPDATED`, `COST_ENTRY_DELETED`, `PROJECT_ESTIMATE_UPDATED`, `EXCHANGE_RATE_UPDATED`. Metadata may hold the kind, amount, hours-free totals, project id and the rates (`oldRate`, `newRate`), and never the note.
- Every new route and schema goes into `docs/api/openapi.yaml` in the task that adds it, by hand: paths go before the line `components:`, schemas are appended at the end of the file, following the part B entries. `ContractRoutesTest` fails until every new controller route is listed.
- Browser checks go into a new Part 12 of `docs/testing/browser-acceptance.md`, placed before "Records" (which becomes Part 13, with its step renumbered). Never mark a step done.
- Plan choices for things the spec left open: the Months tab covers the current month and the 11 before it; the Projects tab sends rows already sorted (usable margin best first, then the "Margin not available" group by project name); report routes are `GET`s with no request body.

## Review Focus

1. A project whose only activity is a cost entry (no invoices): listed, margin is negative, percent is "—", not an error or a missing row. (Task 5.)
2. Month edges in India time: a cost entry dated the last day of a month and one dated the first day of the next; an invoice issued on the first of a month; an AI run created at 20:00 UTC on the last day of a month lands in the next month. (Tasks 4 and 5.)
3. Hours times rate rounding: 33.33 hours at 750.50 gives 25,014.17 (half up), and the listed entry still shows the hours and rate. (Task 2.)
4. No exchange rate set and AI cost above 0: margin is "unavailable" with `NO_RATE`, but revenue, entered costs and the AI cost in dollars still show; setting the rate makes the margin appear without any other change. (Task 5.)
5. An invoice cancelled after it was counted: it leaves its project's revenue and its month at once. (Task 5.)

---

### Task 1: V13 schema and the module

**Files:**
- Create: `backend/src/main/resources/db/migration/V13__project_profitability.sql`, `backend/src/test/java/com/projectbrain/ProfitabilitySchemaTest.java`
- Modify: `backend/src/test/java/com/projectbrain/ArchitectureTest.java`

**Interfaces:**
- Follow `V12` for composite `(organization_id, id)` keys, `ENABLE` and `FORCE` RLS, the `organization_id = brain.current_org_id()` policy for `brain_app`, `version bigint` on editable rows, and `SET search_path = ''` on functions (there are none here).
- `cost_entries(id uuid PK, organization_id, project_id, incurred_on date, kind text CHECK IN ('DEVELOPER','INFRASTRUCTURE','OTHER'), note text 1–200, hours numeric(8,2), hourly_rate numeric(12,2), amount numeric(14,2) CHECK > 0, created_by, created_at, updated_at, version)`. FK `(organization_id, project_id)` to `projects`. Checks: `(hours IS NULL) = (hourly_rate IS NULL)`; hours and rate only when `kind = 'DEVELOPER'`; hours `> 0` when set. Index `(organization_id, project_id, incurred_on DESC)`.
- `project_estimates(organization_id, project_id, developer numeric(14,2) >= 0, infrastructure numeric(14,2) >= 0, ai numeric(14,2) >= 0, updated_by, updated_at, version bigint, PRIMARY KEY (organization_id, project_id))`, FK to `projects`.
- `profitability_settings(organization_id PK, usd_to_inr_rate numeric(10,4) CHECK > 0 AND <= 10000, updated_by, updated_at, version bigint)`.
- Grants to `brain_app`: `SELECT, INSERT, UPDATE, DELETE` on `cost_entries`; `SELECT, INSERT, UPDATE` on the other two. No `brain_migrator` policies and no portal read policy.

- [ ] **Step 1:** Write failing `ProfitabilitySchemaTest` (extend `TeamApiTestBase`, connect as `brain_app` like `CommercialBillingSchemaTest`): RLS is forced on the three tables; each table hides another organization's rows; a portal context (only `app.current_client_id` and `app.current_user_id` set) reads zero rows from all three; hours without a rate is a check violation; hours on `INFRASTRUCTURE` is a check violation; amount `0` is a check violation; a rate of `0` or `10001` is a check violation. Add `"profitability"` to `ArchitectureTest.MODULES`.
- [ ] **Step 2:** Run `cd backend && ./mvnw -q test -Dtest=ProfitabilitySchemaTest`. Expected: FAIL.
- [ ] **Step 3:** Write the migration.
- [ ] **Step 4:** Run `./mvnw -q verify`. Expected: all pass, including every existing test.
- [ ] **Step 5:** Commit `feat: add project profitability schema`.

### Task 2: Cost entries

**Files:**
- Create in `backend/src/main/java/com/projectbrain/profitability/`: `CostEntryController.java`, `CostEntryService.java`, `CostEntryStore.java`
- Modify: `docs/api/openapi.yaml`, `backend/src/test/java/com/projectbrain/support/CommercialApiTestBase.java` (no change needed if only existing helpers are used)
- Test: `backend/src/test/java/com/projectbrain/CostEntryApiTest.java`

**Interfaces:**
- Consumes `OrgTx.inOrg(orgId, Permission, Supplier)`, `AuditLog.record`, `Money.round`, `Money.requireInRange`, `project.api.ProjectLookup` (to refuse a project that is not in the organization with `404`; use the same lookup the scope version code uses, `requireStatus`).
- Routes: `GET /projects/{projectId}/cost-entries` (newest first by `incurred_on`, then `created_at`, at most 500); `POST /projects/{projectId}/cost-entries {incurredOn, kind, note, amount?, hours?, hourlyRate?}`; `PUT /cost-entries/{id} {incurredOn, kind, note, amount?, hours?, hourlyRate?, version}`; `DELETE /cost-entries/{id}`. All `MANAGE_COMMERCIAL`.
- Response view: `{id, projectId, incurredOn, kind, note, hours, hourlyRate, amount, version}`; money and hours as strings with 2 decimals.
- Rules in `CostEntryService`: when `hours` and `hourlyRate` are given and `amount` is empty, `amount = Money.round(hours × hourlyRate)`; the messages in Global Constraints apply; the version must match on `PUT` (`409` "The cost entry was changed by someone else. Reload and try again.").

- [ ] **Step 1:** Write failing `CostEntryApiTest` (extend `CommercialApiTestBase`): an Admin adds an infrastructure entry with an amount and it is listed; a developer entry with 33.33 hours at 750.50 gives `25014.17` and keeps hours and rate; hours without a rate, hours on infrastructure, hours with an amount, and nothing at all each give their exact `422` message; an amount over the limit gives `422`; a Member and a Viewer get `403` on every route; another organization's project gives `404`; edit with the right version works and a stale version gives `409`; delete works; a deleted entry is gone; audit actions are written once each and `auditsMentioning(o, "<the note>")` is `0`.
- [ ] **Step 2:** Run `./mvnw -q test -Dtest=CostEntryApiTest`. Expected: FAIL.
- [ ] **Step 3:** Implement the store, service and controller; add the routes and schemas to `docs/api/openapi.yaml`.
- [ ] **Step 4:** Run `./mvnw -q verify`. Expected: all pass.
- [ ] **Step 5:** Commit `feat: add project cost entries`.

### Task 3: Estimates and the exchange rate

**Files:**
- Create in `profitability/`: `EstimateController.java`, `EstimateService.java`, `EstimateStore.java`, `ExchangeRateController.java`, `ExchangeRateService.java`, `ExchangeRateStore.java`
- Modify: `docs/api/openapi.yaml`
- Test: `EstimateApiTest.java`, `ExchangeRateApiTest.java`

**Interfaces:**
- `GET /projects/{projectId}/estimates` returns `{developer, infrastructure, ai, version}` (each a string or null; all null and version `0` when none saved). `PUT /projects/{projectId}/estimates {developer?, infrastructure?, ai?, version}` upserts, `MANAGE_COMMERCIAL`, version check as in Task 2, audit `PROJECT_ESTIMATE_UPDATED` with the three amounts.
- `GET /exchange-rate` (`MANAGE_COMMERCIAL`) returns `{usdToInr, version}` (`usdToInr` null and version `0` until set). `PUT /exchange-rate {usdToInr, version}` is `APPROVE_COMMERCIAL`, bounds as in Global Constraints, audit `EXCHANGE_RATE_UPDATED` with `oldRate` and `newRate`.
- `profitability/ExchangeRateStore.java` exposes package-private `Optional<BigDecimal> rate(UUID orgId)` for Task 5.

- [ ] **Step 1:** Write failing tests. `EstimateApiTest`: empty estimates for a new project; an Admin saves two of three and the third stays null; a negative number gives `422`; stale version `409`; a Member gets `403`; another organization's project `404`; audit written. `ExchangeRateApiTest`: unset by default; the Owner sets `83.5000`; an Admin gets `403` on `PUT` but can `GET`; `0` and `10001` give `422` "Give a rate above 0 and up to 10,000."; a second change records `oldRate` and `newRate`; stale version `409`.
- [ ] **Step 2:** Run `./mvnw -q test -Dtest='EstimateApiTest,ExchangeRateApiTest'`. Expected: FAIL.
- [ ] **Step 3:** Implement and add routes and schemas to `docs/api/openapi.yaml`.
- [ ] **Step 4:** Run `./mvnw -q verify`. Expected: all pass.
- [ ] **Step 5:** Commit `feat: add project estimates and the exchange rate`.

### Task 4: Revenue and AI cost reads

**Files:**
- Create: `backend/src/main/java/com/projectbrain/billing/api/BillingReports.java`, `billing/BillingReportsImpl.java`, `backend/src/main/java/com/projectbrain/agent/api/AiCosts.java`, `agent/AiCostsImpl.java`
- Test: `BillingReportsTest.java`, `AiCostsTest.java`

**Interfaces:**
- `billing.api.BillingReports` (must run inside an organization transaction; each method is a fixed number of queries, never one per project):
  - `List<ProjectRevenueRow> revenueByProject(UUID orgId)` where `record ProjectRevenueRow(UUID projectId, String currency, BigDecimal invoicedSubtotal, BigDecimal invoicedTotal, BigDecimal received, BigDecimal receivedExTax, boolean mixedCurrencies)`. Counts sent, partly paid and paid invoices only. When a project has more than one currency, return one row with the most used currency's figures and `mixedCurrencies = true`. `receivedExTax` is the sum over those invoices of `amount_paid × subtotal / total` (skip invoices with total 0), rounded half up to 2 places.
  - `List<MonthlyRevenueRow> invoicedByMonth(UUID orgId, YearMonth from, YearMonth to)` where `record MonthlyRevenueRow(YearMonth month, String currency, BigDecimal invoicedSubtotal, int invoiceCount)`, by `issue_date`, same status rule, one row per month and currency.
  - `List<MonthlyReceivedRow> receivedByMonth(UUID orgId, YearMonth from, YearMonth to)` where `record MonthlyReceivedRow(YearMonth month, String currency, BigDecimal received)`, by `payments.received_on` for payments with `voided_at IS NULL` on invoices of those statuses, tax included.
- `agent.api.AiCosts`: `List<AiCostRow> costByProjectAndMonth(UUID orgId)` where `record AiCostRow(UUID projectId, YearMonth month, BigDecimal costUsd)`, months in `Asia/Kolkata`. It sums `ai_runs.cost_usd` and prices `knowledge_answers` with `ModelPricing.cost(provider, model, input, output)` the same way `UsageQueries` does (group knowledge answers by project, month, provider and model before pricing). It must not change what the usage page shows.
- Test seeding: add `seedAiRun(Org o, UUID project, String costUsd, String createdAtIso)` to `support/CommercialApiTestBase.java` (copy the requirement-document and `ai_runs` inserts from `CrmApiTestBase.seedStory`).

- [ ] **Step 1:** Write failing tests. `BillingReportsTest` (extend `CommercialApiTestBase`, call the bean inside `orgTx.withOrgContext(owner, org, ...)`): a sent 1000 + 18% invoice with 590 paid gives subtotal `1000.00`, total `1180.00`, received `590.00`, `receivedExTax` `500.00`; drafts and cancelled invoices are ignored; two currencies set `mixedCurrencies`; `invoicedByMonth` puts an invoice issued `2026-12-01` in `2026-12` and one issued `2026-11-30` in `2026-11`; `receivedByMonth` ignores voided payments; every method works for an organization with no invoices. `AiCostsTest`: an `ai_runs` row created `2026-12-31T20:00:00Z` lands in `2027-01` (India time); a priced knowledge answer is included; for the same data the all-time sum per project equals `UsageQueries`' total for that project (read it through `GET /usage`).
- [ ] **Step 2:** Run `./mvnw -q test -Dtest='BillingReportsTest,AiCostsTest'`. Expected: FAIL.
- [ ] **Step 3:** Implement the two interfaces and their implementations.
- [ ] **Step 4:** Run `./mvnw -q verify`. Expected: all pass.
- [ ] **Step 5:** Commit `feat: add revenue and AI cost reads for reports`.

### Task 5: The reports

**Files:**
- Create in `profitability/`: `ReportController.java`, `ReportService.java`, `ReportMath.java`, `ReportViews.java`
- Modify: `docs/api/openapi.yaml`
- Test: `ProjectsReportApiTest.java`, `ProjectReportApiTest.java`, `MonthsReportApiTest.java`, `ReportMathTest.java`

**Interfaces:**
- Consumes `BillingReports`, `AiCosts`, `ExchangeRateStore.rate`, `CostEntryStore` (sums by project and by kind and by month), `EstimateStore`, `project.api.ProjectLookup` (names and status; add a list read to `project.api` if none exists, one query), and `crm.api.ClientDirectory.clientOfProject` or a new one-query list of project client names (add `Map<UUID, String> clientNamesByProject(UUID orgId)` to `ClientDirectory` and its implementation).
- `ReportMath` (package-private, pure functions, no database): `Margin margin(BigDecimal revenue, BigDecimal actualCost)` returning amount and percent (percent null when revenue is 0), rounded half up to 2 places; `BigDecimal aiRupees(BigDecimal usd, BigDecimal rate)` = `Money.round(usd × rate)` for one project-month bucket; `Optional<String> unavailable(String revenueCurrency, boolean mixed, boolean hasAiCost, Optional<BigDecimal> rate)` returning the reason code with order `MIXED_CURRENCY`, then `NOT_INR`, then `NO_RATE`.
- `GET /reports/projects?activeOnly=true` (`MANAGE_COMMERCIAL`) returns `{rate, rows[]}`. A row is `{projectId, name, status, clientName, currency, revenueInvoiced, revenueReceived, actualCost, marginInvoiced, marginInvoicedPercent, marginReceived, marginReceivedPercent, marginUnavailable}` with the margin fields null when unavailable. Rows are sorted: usable margin by `marginInvoiced` best first, then unavailable ones by name. A project is a row when it has any invoiced revenue, cost entry, estimate or AI cost. `activeOnly` defaults to `true` and keeps projects with status `ACTIVE`.
- `GET /reports/projects/{projectId}` returns the revenue block (`currency`, `invoiced`, `received`, `receivedExTax`), `costs` as five lines `DEVELOPER`, `INFRASTRUCTURE`, `AI`, `OTHER` each `{kind, estimated, actual, difference, overEstimate}` (estimated null when none was given; `overEstimate` true when estimated is set and actual is above it; the AI line's actual is in rupees when the rate is set, otherwise null with `aiCostUsd` shown and `overEstimate` false), `aiCostUsd`, `rate`, `actualCostTotal`, both margins and `marginUnavailable`.
- `GET /reports/months` returns 12 months, the current one first: `{month, revenueInvoiced, actualCost, result, resultUnavailable, receivedInclTax, otherCurrencyInvoices}`, using only INR revenue; `otherCurrencyInvoices` is how many non-INR invoices that month were left out; `result` is null and `resultUnavailable` is `NO_RATE` for a month with AI cost above 0 and no rate. Project and months AI cost both use `ReportMath.aiRupees` per project-month bucket.

- [ ] **Step 1:** Write failing tests. `ReportMathTest`: margin of 1000 and 600 is 400 and `40.00` percent; revenue 0 gives no percent; `aiRupees("1.234567", "83.5")` is `103.09`; the unavailable order. `ProjectsReportApiTest`: a project with only a cost entry is a row with a negative margin and null percent; ranking order; a USD-revenue project and a mixed-currency project are in the bottom group with their reasons and their entered costs still shown; archived projects only with `activeOnly=false`; no rate and AI cost gives `NO_RATE`, then setting the rate makes the margin appear; a cancelled invoice leaves the revenue; Member and Viewer `403`; the portal and another organization see nothing. `ProjectReportApiTest`: estimate against actual with `overEstimate`; the AI row with and without a rate; the sum of the lines equals `actualCostTotal`; project `404` for another organization. `MonthsReportApiTest`: 12 months in order; a cost entry on the last day of a month and one on the first of the next land in different months; an AI run at `20:00Z` on the last day lands in the next month; a USD invoice is left out and counted; a month with AI cost and no rate has a null result; a cancelled invoice leaves its month; the Projects tab's total AI cost over all months equals the Months tab's AI cost summed.
- [ ] **Step 2:** Run `./mvnw -q test -Dtest='ReportMathTest,ProjectsReportApiTest,ProjectReportApiTest,MonthsReportApiTest'`. Expected: FAIL.
- [ ] **Step 3:** Implement and add routes and schemas to `docs/api/openapi.yaml`.
- [ ] **Step 4:** Run `./mvnw -q verify`. Expected: all pass.
- [ ] **Step 5:** Commit `feat: add project profitability reports`.

### Task 6: Screens: Reports, Projects tab and Months tab

**Files:**
- Create in `frontend/src/features/reports/`: `useReports.ts`, `ReportsPage.tsx`, `ProjectsReport.tsx`, `MonthsReport.tsx`, `ExchangeRateStrip.tsx`, `reportFormat.ts`, `Reports.test.tsx`
- Modify: `frontend/src/AppRoutes.tsx` (`reports`, `reports/projects/:projectId`), `frontend/src/components/AppLayout.tsx` (Reports link when `MANAGE_COMMERCIAL`), `frontend/src/api/schema.d.ts` (run `npm run api:types`)

**Interfaces:**
- `useReports.ts` wraps Task 3 and Task 5's routes: `useProjectsReport(orgId, activeOnly)`, `useProjectReport(orgId, projectId)`, `useMonthsReport(orgId)`, `useExchangeRate(orgId)`, `useSaveExchangeRate(orgId)`. Any change invalidates every `['reports', orgId]` query.
- `reportFormat.ts`: `unavailableText(code, currency?)` returning the exact texts in Global Constraints; reuse `formatMoney` and `STATUS_LABELS`-style helpers from `features/commercial/moneyFormat.ts`.
- `ReportsPage` has two tabs, **Projects** (default) and **Months**, and the `ExchangeRateStrip` above them: shows the rate or "Exchange rate not set", and an edit form only when `can('APPROVE_COMMERCIAL')`. The page is closed to people without `MANAGE_COMMERCIAL` (an `InlineAlert`, like `CommercialPage`).
- `ProjectsReport`: the ranked rows, an "Active only" checkbox (checked), a separate "Margin not available" list with the reason text, each row linking to `/orgs/:orgId/reports/projects/:projectId`. `MonthsReport`: a table with a "Result" column that shows "—" and the reason when unavailable, and a footnote line when `otherCurrencyInvoices > 0`.

- [ ] **Step 1:** Write failing `Reports.test.tsx` (use `serve`, `json`, `renderAt` and `BASE` from `features/quality/testSupport`, and mock `../../auth/supabase` as the other screen tests do): rows show in the given order with margin and percent; a project with `marginUnavailable: 'NOT_INR'` shows "Revenue is in USD. Margin needs rupees." in the bottom group; unchecking "Active only" sends `activeOnly=false`; the Months tab shows "—" with the no-rate text and the "left out" footnote; the exchange rate form is visible to an Owner and missing for an Admin; "Exchange rate not set" shows when the rate is null; a Member sees the closed message; the Reports link shows for an Admin and not for a Member.
- [ ] **Step 2:** Run `cd frontend && npx vitest run src/features/reports`. Expected: FAIL.
- [ ] **Step 3:** Implement.
- [ ] **Step 4:** Run `npm test -- --run && npm run lint && npm run build`. Expected: all pass.
- [ ] **Step 5:** Commit `feat: add the reports, projects and months tabs`.

### Task 7: Screens: project detail, estimates and cost entries

**Files:**
- Create in `frontend/src/features/reports/`: `ProjectReportPage.tsx`, `EstimatesForm.tsx`, `CostEntries.tsx`, `ProjectReport.test.tsx`
- Modify: `useReports.ts` (cost entry and estimate hooks), `frontend/src/api/schema.d.ts` if needed

**Interfaces:**
- `ProjectReportPage` shows the revenue block (invoiced, received, with "Tax is not counted as revenue"), the cost table (estimated, actual, difference, an "Over estimate" badge), the AI line (dollars, the rate, rupees, or "no comparison until the rate is set"), both margins or the unavailable text, the `EstimatesForm`, `CostEntries`, and a **Print** button using `window.print()` (hidden when printing with the existing `no-print` class).
- `CostEntries`: a list (kind, date, note, amount; "40 h × ₹800" for developer entries with hours) with Edit and Delete, and an add form. For kind Developer the form has optional Hours and Hourly rate fields; when both are filled the amount field is disabled and shows the calculated value live (`round half up`, display only).

- [ ] **Step 1:** Write failing `ProjectReport.test.tsx`: the cost table shows the Over estimate badge only for the kind that is over; the AI row text with and without a rate; the revenue note about tax; adding a developer entry with hours 33.33 and rate 750.50 shows `25,014.17` live and sends `hours` and `hourlyRate` without `amount`; hours on an Infrastructure entry are not offered; the server's `422` message shows in the form; delete removes the row; saving estimates sends only the filled numbers with the version.
- [ ] **Step 2:** Run `npx vitest run src/features/reports`. Expected: FAIL.
- [ ] **Step 3:** Implement.
- [ ] **Step 4:** Run `npm test -- --run && npm run lint && npm run build`. Expected: all pass.
- [ ] **Step 5:** Commit `feat: add the project report, estimates and cost entry screens`.

### Task 8: Records and acceptance

**Files:**
- Create: `docs/decisions/0011-project-profitability.md`
- Modify: `docs/status.md`, `docs/testing/browser-acceptance.md`, `docs/api/openapi.yaml` (check only)

**Interfaces:**
- ADR 0011 covers: live calculation and why monthly summaries and putting it in `billing` were rejected; what revenue (before tax) and received (tax taken out in proportion) and gross margin mean; the exchange-rate rule (one current rate, no default, Owner only, margin hidden rather than wrong); the "margin not available" cases; months in India time and the per-project-month AI rounding; no new permission and no portal policy; consequences (no charts or export, no hours timers, direct costs only, one rate).
- New browser Part 12 before "Records" (Records becomes Part 13 and its step is renumbered after the new steps): Owner sets the exchange rate and an Admin cannot; add estimates to a project; add a developer entry with hours and rate and an infrastructure entry; open **Reports** and see the project ranked with margin; see Over estimate when a cost passes its estimate; check a project with only costs (negative margin, no percent); check the Months tab and its footnote; check that a Member has no Reports link and that opening the address shows the closed message; check that a client in the portal can open no report. Add the new audit actions to the Records step. No step marked passed.
- `docs/status.md`: Phase 9 part C built, test counts from the final full run, `V13` not applied, known gaps (no charts or export, one exchange rate, direct costs only, hours are a calculator only), and the deferred minor findings of the final review.

- [ ] **Step 1:** Run the full suites: `cd backend && ./mvnw -q verify`, `cd frontend && npm test -- --run && npm run lint && npm run build`. Expected: all pass. Record the counts.
- [ ] **Step 2:** Write the ADR, the browser Part and the status update with those counts.
- [ ] **Step 3:** Run `git fetch origin` then `git diff origin/main --stat`, and grep that diff for keys, `.env`, `docs/product/`, `rzp_` and personal email. Expected: none.
- [ ] **Step 4:** Commit `docs: add Phase 9 part C records`.
