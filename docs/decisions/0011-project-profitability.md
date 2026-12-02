# ADR 0011: Project Profitability and Reporting

Status: Accepted for dummy data only
Date: 2026-12-02
Builds on: ADR 0001 to ADR 0010, `docs/superpowers/specs/2026-12-02-phase-9c-profitability-reporting-design.md`

## Context

After part B the developer could bill clients, but nothing answered "did this project make money?". AI cost was tracked per project in dollars on the usage page, invoices were in rupees, and developer time and hosting costs were recorded nowhere.

## Decision

**A `profitability` module that calculates live**

- A new `profitability` module owns cost entries, per-project estimates and the exchange rate. Every report is worked out when it is opened, from invoices and payments (through `billing.api.BillingReports`), AI cost (through `agent.api.AiCosts`), project names (`project.api.ProjectLookup.names`) and client names (`crm.api.ClientDirectory.clientNamesByProject`). Each read is a fixed number of queries, never one per project.
- Nothing is stored twice, so a correction shows at once and numbers cannot go stale.
- Rejected: putting it inside `billing` (money-in code would mix with cost code and billing would read AI usage), and stored monthly summaries refreshed by a job (stale or wrong after a correction, and a scheduled job).

**What the numbers mean**

- Revenue is the invoice **subtotal, before tax**, of invoices that are sent, partly paid or paid. Drafts and cancelled invoices never count, so cancelling an invoice removes it from its project and month.
- Revenue received is the amount paid with the tax part taken out in proportion (`amount_paid × subtotal ÷ total` per invoice), because payments do not say how much was tax.
- Actual cost is developer, infrastructure and other cost entries plus AI cost in rupees. Gross margin is revenue minus actual cost, as an amount and a percent of revenue (no percent when revenue is 0). It is shown on invoiced and on received revenue.
- Estimates are three optional numbers per project (developer, infrastructure, AI), in rupees. A kind whose actual is above a given estimate shows "Over estimate".

**Cost entries**

- A cost entry is a project, a date, a kind (`DEVELOPER`, `INFRASTRUCTURE`, `OTHER`), a note and an amount in rupees. A developer entry may give hours and an hourly rate instead of an amount; the server works out `round(hours × rate)` half up and keeps the hours and rate. There are no task timers: hours are a calculator only.
- Entries can be edited and deleted, with every change audited without the note. A wrong cost is normally just fixed, unlike append-only follow-ups.

**The exchange rate**

- One US dollar to rupee rate per organization, above 0 and up to 10,000, set only by the Owner. There is **no default**: pricing values are configurable, not hardcoded (PRD 3.4). Changing it changes every AI cost and margin immediately; old rates are not kept, and each change is audited with the old and new rate.
- AI cost in rupees is rounded once per project per calendar month (sum that bucket's dollars, times the rate), so the Projects tab and the Months tab agree to the paisa.

**A wrong margin is worse than none**

- A margin is hidden, with a reason, when revenue is not in rupees (`NOT_INR`), when a project has invoices in more than one currency (`MIXED_CURRENCY`), or when AI cost is above 0 and no rate is set (`NO_RATE`). Revenue and the entered costs still show. Such projects sit in their own "Margin not available" group at the bottom of the ranking, with no totals row.
- The Months tab counts only rupee invoices and says how many it left out. It shows no result for a month with AI cost and no rate (`NO_RATE`), or for a month where invoices in another currency were left out (`OTHER_CURRENCY`), because the costs of those projects are still in the cost column and the result would be wrong.
- A project with invoices in more than one currency shows no revenue figures at all, not the most used currency's figures as if they were all of it.

**Months and time zones**

- Reports use calendar months in `Asia/Kolkata`, including AI cost. The usage page keeps its own UTC month, so per-month AI figures can differ near month edges; all-time totals agree with it.

**Permissions and isolation**

- No new permission. Reading reports and writing cost entries and estimates need `MANAGE_COMMERCIAL` (Owner and Admin); setting the exchange rate needs `APPROVE_COMMERCIAL` (Owner). Members, Viewers and clients see nothing.
- The new tables have no portal policy and no `brain_migrator` policy, so a portal transaction (which never sets the organization) reads zero rows from them. Costs and margin are not in MCP or any agent's context.

## Consequences

- Part C adds `V13` and does not edit any earlier table's policy.
- There are no charts, no export, no scheduled or emailed reports, and costs that belong to no project are left out: gross margin counts direct project costs only.
- Costs are in rupees only; AI cost is the only thing converted, at one current rate.
- Revenue for a project in more than one currency is hidden rather than guessed. Subscription revenue and SaaS plan margins are Phase 10.

## Alternatives rejected

- **Logging hours on every task:** a timer to click all day; the developer would abandon it.
- **Freezing the exchange rate per month:** much more work for little gain for one developer.
- **A default exchange rate:** a hardcoded price value, and a silently wrong margin if it drifts.
