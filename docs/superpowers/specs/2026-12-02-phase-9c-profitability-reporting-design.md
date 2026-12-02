# Phase 9 Part C: Project Profitability and Reporting Design

Status: Approved by the developer on 2026-12-02
Date: 2026-12-02
Builds on: Phase 9 part B design (`2026-12-01-phase-9b-proposals-contracts-billing-design.md`), ADR 0001 to ADR 0010
Roadmap line: PRD addendum section 6 "Project Profitability" (estimated project cost, actual project cost, AI API costs, infrastructure costs, developer costs, revenue, gross project margin), and "Reporting and analytics" (PRD 1.2, roadmap notes).

## 1. Intent

The developer runs a services business. Each client's work is a project inside one organization. Part B can now bill clients. Nothing yet answers "did this project make money?". AI cost is tracked per project in dollars on the usage page, invoices are in rupees, and developer time and hosting costs are not recorded anywhere.

Part C adds, for Owner and Admin only:

1. **Cost entries.** A simple record of what a project cost: developer time, infrastructure, other.
2. **Estimates.** What the developer expected each kind of cost to be.
3. **Reports.** A ranked list of all projects by gross margin, a detail page per project (revenue, each cost kind estimated against actual, margin), and a by-month view.

## 2. Goals

1. Owner and Admin add, edit and delete **cost entries** on a project: date, kind (`DEVELOPER`, `INFRASTRUCTURE`, `OTHER`), a note, and an amount in rupees. For `DEVELOPER` they may give hours and an hourly rate instead, and the server works out the amount.
2. Owner and Admin type up to three **estimates** per project: developer, infrastructure and AI cost, each optional.
3. **AI cost** comes automatically from the existing usage records (agent runs, AI runs and priced knowledge answers), converted to rupees at one **exchange rate** the Owner sets.
4. **Revenue** comes from part B's invoices, before tax.
5. **Gross margin** per project: revenue minus actual cost, as an amount and a percent. It is shown on invoiced revenue and on received revenue.
6. **Reports** has two tabs: **Projects** (every project ranked by margin, worst last; click one for its detail) and **Months** (the last 12 months of revenue invoiced, costs and result).
7. Every cost entry, estimate and rate change is audited.
8. Phases 1 to 9B keep working unchanged.

## 3. Non-goals

- Logging hours on tasks or timers. Developer cost is a cost entry; the optional hours and rate fields are a calculator only.
- Costs that belong to no project (a laptop, general internet, office). Gross margin counts direct project costs only. Such a cost is put on a project as **Other**, or left out.
- Costs in a currency other than rupees. Cost entries are INR. Only AI cost is converted, from dollars.
- Charts, graphs, CSV or PDF export, scheduled or emailed reports. Plain tables, printable with the browser.
- Budget alerts or limits on project cost. The usage page's monthly AI budget stays as it is.
- Subscription revenue and SaaS plan margins (Phase 10).
- Refunds and credit notes (not in part B either).
- Anything for clients. Costs and margin never appear in the portal.
- Costs or margin in MCP or in any agent's context.
- An exact exchange rate per day or per month. One current rate, changed when the developer wants.

## 4. Anti-goals

These would make part C a failure even if it works:

- A cost, estimate, rate or margin visible to a Member, a Viewer or a client, through any API or SQL path.
- A margin shown as if it were right when it is not: revenue in a currency other than rupees, or AI cost present but no exchange rate set.
- A report number that cannot be traced back to entries, invoices and usage records.
- Tax counted as revenue.
- Changing the security rules of existing tables to make room for reports.

## 5. Constraints

- 8 GB M1 laptop, dummy data only, public GitHub repository with no keys or personal email.
- Spring makes all data and permission decisions; both the app and the database guard data (ADR 0001).
- Migrations up to `V12` are merged; `V9` to `V12` are not applied to Supabase yet. Part C adds `V13` and must not edit earlier migrations.
- Modules talk only through their `api` packages (ArchUnit).
- Money is `numeric(14, 2)` and `BigDecimal`, rounded half up to 2 places, sent as strings. The exchange rate is `numeric(10, 4)`.
- Months are calendar months in `Asia/Kolkata`.

## 6. Approaches

Three ways to build part C were considered. The developer chose **1**.

- **1. A new `profitability` module that calculates live (chosen).** It owns cost entries, estimates and the exchange rate. Every report is worked out when opened, reading invoices and payments through `billing`'s `api` and AI cost through a new small `agent` `api`. Nothing is stored twice, so numbers cannot go stale and a correction shows at once. Trade-off: each report recalculates when opened, which is instant for one developer's projects.
- **2. Put it inside the `billing` module.** Less wiring, but billing would also read AI usage, and money-in code would mix with cost and margin code. Rejected.
- **3. Stored monthly summaries refreshed by a job.** Faster on huge data, but numbers can be stale or wrong after a correction, and it needs a scheduled job. Rejected.

## 7. Design

### 7.1 Modules

- **`profitability`** (new): cost entries, estimates, the exchange rate, and the report queries. It reads revenue from `billing.api`, AI cost from `agent.api`, project names and status from `project.api`, and client names from `crm.api`.
- **`billing`** (existing): `api` gains the reads part C needs without one call per project: revenue for every project of an organization, and revenue by month. `BillingTotals.projectRevenue` from part B stays.
- **`agent`** (existing): gains `agent.api.AiCosts`, which returns AI cost in dollars per project and per month, for agent runs, AI runs and knowledge answers, using the same pricing rules as the usage page. It must not change what the usage page shows.

### 7.2 Who can do what

- **Read reports and cost entries, add and edit cost entries and estimates:** `MANAGE_COMMERCIAL` (Owner and Admin). No new permission. *(Claude's call: the same people already see invoices and revenue.)*
- **Set the exchange rate:** Owner only (`APPROVE_COMMERCIAL`), because it changes every margin.
- Members, Viewers and clients see nothing from part C. The new **Reports** link shows only with `MANAGE_COMMERCIAL`.

### 7.3 Cost entries

- Belongs to a project. Fields: date incurred, kind, note (1 to 200 characters), and either an amount or hours plus an hourly rate. Amount is more than 0, up to 999,999,999,999.99. Hours are more than 0 and up to 9,999.99. The hourly rate is 0 or more.
- When hours and rate are given the server sets `amount = round(hours × rate)`, and a given amount is refused (`422`). Hours and rate are allowed only for `DEVELOPER`. They are kept on the entry so the screen can show "40 h × ₹800". *(Claude's call: the server, not the browser, is the source of the number.)*
- Entries can be edited (version check) and deleted by Owner and Admin. Each change is audited. *(Claude's call: unlike follow-ups, a wrong cost is normally just fixed.)*
- A project's entries are listed newest first, up to 500.
- Unlinked, archived and client-less projects can have entries too. Cost does not need a client.

### 7.4 Estimates and the exchange rate

- **Estimates:** one row per project with three optional amounts (developer, infrastructure, AI), each 0 or more and all **in rupees**, including the AI one. They are plain numbers the developer types; nothing is calculated from the contract. *(Claude's call: rupees, so every estimate compares with an actual in the same unit.)*
- **Exchange rate:** one row per organization: US dollars to rupees, more than 0 and at most 10,000, four decimals. There is **no default**: pricing values are configurable, not hardcoded (PRD 3.4). Until the Owner sets it, AI cost is shown in dollars only.
- Changing the rate changes every AI cost and margin immediately. Old rates are not kept; each change is audited with the old and new rate. *(Developer agreed: one current rate.)*

### 7.5 What the numbers mean

For one project:

- **Revenue invoiced** = the sum of invoice **subtotals** (before tax) of invoices that are sent, partly paid or paid, ignoring drafts and cancelled ones. Tax is not revenue.
- **Revenue received** = the amount paid on those invoices, with the tax part taken out in proportion: `received × subtotal / total` per invoice. *(Claude's call: payments do not say how much is tax, and this keeps margin honest.)*
- **Actual cost** = developer entries + infrastructure entries + other entries + **AI cost in rupees** (AI dollars × exchange rate).
- **Estimated cost** = the sum of the estimates that were given. A kind with no estimate shows "no estimate".
- **Gross margin** = revenue minus actual cost, shown for invoiced revenue and for received revenue. **Margin percent** = margin ÷ revenue, shown as "—" when revenue is 0.
- A cost kind where actual is above a given estimate shows an **Over estimate** badge.
- **When margin is not shown:** if the project's revenue is in a currency other than INR (the billing read reports one currency per project), revenue and margin show "Revenue is in USD. Margin needs rupees." If AI cost is above 0 and no exchange rate is set, margin shows "Set the exchange rate to include AI cost." Revenue and the entered costs still show. *(Claude's call: a wrong margin is worse than none.)*
- AI runs on the free tier cost 0 dollars in the records, so AI cost can be 0 for real.
- **AI estimate:** actual AI cost is in rupees once a rate is set, and is compared with the AI estimate then. While no rate is set and AI cost is above 0, the AI row shows dollars and "no comparison until the rate is set", and no Over estimate badge. *(Claude's call.)*
- **Mixed currencies:** the billing read adds a flag when a project has invoices in more than one currency. Then revenue shows "Invoices in more than one currency. Margin needs one." and margin is hidden, instead of showing the most used currency's figures as if they were all of it. *(Claude's call.)*
- **Cancelled invoices** are not revenue, so cancelling a sent invoice removes it from the month and the project it was in. Sent invoices always have an issue date, which puts them in a month.
- **Rounding:** AI cost in rupees is worked out per project per calendar month: sum that bucket's dollars, multiply by the rate, round half up to 2 places. A project's AI cost is the sum of its month buckets, and the Months tab's AI cost is the sum of the same buckets, so the two tabs agree to the paisa. *(Claude's call.)*
- **Months** are calendar months in `Asia/Kolkata` everywhere in part C, including AI cost. The usage page's own month (UTC) is not changed, so per-month AI figures can differ from it near month edges. Totals over all time must agree with the usage page. *(Claude's call.)*
- Every AI run, AI run step and knowledge answer already belongs to a project, so AI cost always lands on a project.
- **Active** means the project's status is `ACTIVE` (projects are only `ACTIVE` or `ARCHIVED`). A project with revenue or cost that is archived shows under "all".

### 7.6 Reports screens

**Reports** in the navigation (Owner and Admin).

- **Projects tab:** one row per project that has any revenue, cost entry, estimate or AI cost: project, client name, revenue invoiced, revenue received, actual cost, margin invoiced and its percent. Sorted by margin invoiced, best first. Projects whose margin cannot be shown (7.5) sit in a separate group at the bottom, "Margin not available", with the reason. There is no totals row. A project filter: active only (default) or all. Click a row for the detail.
- **Project detail:** the revenue block (invoiced, received, with the note that tax is excluded), a table of the three cost kinds plus AI plus other with estimated, actual and the difference, the margins, the **Estimates** form, the **AI cost** line (dollars, rate, rupees), and the **Cost entries** list with add, edit and delete. A printable view.
- **Months tab:** the last 12 months including this one, newest first. Per month: revenue invoiced (by invoice issue date), actual cost (entries by date incurred and AI cost by month), and the result (revenue minus cost). A column **Received (incl. tax)** by payment date is shown for information and is not part of the result. **Only invoices in rupees count**: invoices in another currency are left out, and a line under the table says how many were left out and in which month. For a month with AI cost above 0 and no exchange rate set, or with invoices left out for their currency, the result shows "—" with the reason (`NO_RATE` or `OTHER_CURRENCY`; the costs of the left-out projects are still in the cost column, so a result would be wrong); revenue and entered costs still show. A project with invoices in more than one currency shows no revenue figures, only the reason. The billing read therefore returns revenue by month **per currency**. *(Claude's call: a wrong result is worse than none.)*
- **Settings strip** on the Reports page: the exchange rate (Owner edits, Admin reads).
- Everything is read when the page opens. No page needs more than one request.

### 7.7 Isolation

- New tables are organization-scoped with RLS forced. They have **no** portal policy, so a portal transaction (which never sets the organization) reads zero rows from them.
- `agent.api.AiCosts` and the new `billing.api` reads run inside organization transactions only.
- Tests must prove that a portal transaction reads zero rows from the new tables, that a Member and a Viewer get `403` on every part C route, that an Admin cannot set the exchange rate, and that another organization's entries never appear.

### 7.8 Records

New in `V13`, all organization-scoped with RLS forced, following the existing patterns (composite organization keys, `version` columns, check constraints):

- `cost_entries(id, organization_id, project_id, incurred_on, kind, note, hours, hourly_rate, amount, created_by, created_at, updated_at, version)`. Checks: hours and rate set together and only for `DEVELOPER`; amount more than 0.
- `project_estimates(organization_id, project_id, developer, infrastructure, ai, updated_by, updated_at, version)`, primary key `(organization_id, project_id)`.
- `profitability_settings(organization_id, usd_to_inr_rate, updated_by, updated_at, version)`.
- Audit actions: `COST_ENTRY_CREATED`, `COST_ENTRY_UPDATED`, `COST_ENTRY_DELETED`, `PROJECT_ESTIMATE_UPDATED`, `EXCHANGE_RATE_UPDATED`. Metadata may hold the kind, amount, project id and the rates, and never the note.
- An ADR `0011-project-profitability.md` records the live-calculation choice, what revenue and margin mean, and the exchange-rate rule.

## 8. Testing

- **Spring:** cost entry rules (hours and rate only for developer, amount worked out and refused when also given, bounds, edit with version check, delete, audit without the note); estimates; the exchange rate (Owner only, bounds, audit with old and new rate); margin maths (tax excluded, received with tax taken out in proportion, zero revenue gives no percent, non-INR revenue and missing rate give no margin with the right message, free-tier AI cost of 0); projects with no revenue or only AI cost still listed; the AI estimate comparison with and without a rate; a project with invoices in two currencies hides margin; a cancelled invoice leaves its month; AI cost rounding agrees between the Projects and Months tabs; a project with revenue in USD sits in the "Margin not available" group; the Months tab leaves out and counts non-INR invoices and blanks the result for a month with AI cost and no rate; sorting and the active filter; the months view (month edges in `Asia/Kolkata`, 12 months); AI cost agrees with the usage page for the same data; every route `403` for Member and Viewer; portal reads zero rows; another organization's data never appears; RLS on every new table; ArchUnit module rules.
- **Frontend:** the Reports tabs, the ranked list and filter, the project detail with estimate against actual and the Over estimate badge, the cost entry form with the hours-and-rate calculator, the "Set the exchange rate" and "Revenue is in USD" messages, Owner-only rate editing, and the navigation link only for Owner and Admin.
- **Browser:** a new Part 12 in `docs/testing/browser-acceptance.md` (Records becomes Part 13), not marked passed until the developer runs it.

## 9. Left to the builder

- Exact API paths, field names, page layout and list limits.
- The exact `billing.api` and `agent.api` method shapes, as long as a report needs a fixed number of queries, not one per project.
- How client names are fetched for the ranked list.
- Dummy seed data for manual testing.
