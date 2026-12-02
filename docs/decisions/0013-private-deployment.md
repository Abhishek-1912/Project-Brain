# ADR 0013: Private Deployment Is Documentation Only

Status: Accepted
Date: 2026-12-02
Builds on: ADR 0001, ADR 0012, `docs/deployment/private-deployment.md`

## Context

Some customers will want their data in a place of their own, not in a shared database. The cloud product separates customers by row, which the design accepts for most customers. A customer who needs more than that needs a separate copy of the whole system.

## Decision

- A private deployment is a second, complete copy of Project Brain: its own Supabase project, services, domain, keys and email. The same code runs in every copy.
- Phase 10 delivers a written guide and checklist, `docs/deployment/private-deployment.md`, built on the go-live guide. It covers what belongs to the customer, the first Owner, the instance's plan, upgrades, backup and restore, and a plain list of what is not automated.
- Nothing is automated: no scripts, Terraform, or one-click setup.
- The plan system helps a private copy without extra code: the customer's organization is moved to the `INTERNAL` plan (no limits) by an operator, organization creation is closed, and sign-up is turned off.

## Why automation is deferred

- There is no customer yet, so any script would be written against guesses. Hosts change their screens and prices often, and an untested script is worse than a checklist.
- The guide is the first real test of the process. Whoever does the first private deployment will find what is slow or error-prone, and that is what should be automated.
- A solo developer's time is better spent on the product until a customer asks.

## Consequences

- The first private deployment will take a day or more and may find mistakes in the guide. Fix the guide first.
- Upgrades must be applied to each copy by hand, so the number of copies is limited by the time it takes to look after them.
- Deleting a customer's data is still manual database work.
