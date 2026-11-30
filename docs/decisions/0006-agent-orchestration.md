# ADR 0006: Agent Orchestration

Status: Accepted for dummy data only
Date: 2026-11-29
Builds on: ADR 0001 to ADR 0005, `docs/superpowers/specs/2026-11-26-phase-6-agent-orchestration-design.md`
Updates: ADR 0003 (the AI service may now call tools, in the one way described here)
Updated by: ADR 0007 (coding agents change files in isolated workers)

## Context

Phase 6 lets AI agents do the work of a job role on one task. Agents need to read project knowledge, they spend money, and project text can try to instruct them. Nothing they produce may change the project before a person approves it.

## Decision

**The AI service gets tools through one door**

- LangGraph runs in the Python service, in memory, for one run at a time. The service still has no database access and no user sessions.
- Its only tools are the MCP read tools, reached at `/mcp` with a token made for that run: `list_projects`, `search_knowledge`, `get_architecture`, `list_stories`, `list_tasks`, `list_job_roles` and `list_notes`. Never `ask_project` (it makes its own model call outside the run's limits), never a write tool, and no MCP resources.
- A run token acts as the person who pressed Run, is read-only, carries the agent version's tool list, expires after 16 minutes, is revoked when the run ends, and stops resolving once its run is no longer active. The tool list is filtered for it and every call is checked against it. Refused calls are audited.

**Spring keeps every decision**

- A person starts each run. Nothing starts by itself, and an approval never triggers another agent.
- Spring validates each submission again, runs the contract's checks, and puts the task in review with the person who pressed Run as submitter. Before saving it rechecks that person's access and the project.
- Approval is the existing review flow: the task's job role, with Owner fallback. An agent never approves, and self-approval follows the organization's setting.
- While a run is active the task's status, review actions and deletion are refused.

**Setups and contracts are versioned**

- Agent versions and task contracts never change after saving. A run records which of each it used.

**Spending is bounded**

- Each run has a token cap, which is the smallest of the agent's token limit, what its cost limit buys at the dearer price, and what is left of the month's budget. Steps and time are capped too.
- Each organization has a monthly budget in dollars and tokens (default $5 and 2,000,000). At the warning percent Owners and Admins are warned. At 100% every AI feature that calls a model is refused. Work already running finishes within its own caps.
- Steps and usage are recorded while a run is going, and kept when it fails.
- Model prices are configuration. A run's cost is stored when recorded, so a later price change leaves old runs alone.

## Consequences

- Prompt injection in project text can influence what an agent writes, but cannot make it write to the project, approve, or reach another organization. A reviewer still has to read the work.
- The budget check is not a reservation, so runs started together can pass the limit by at most their own caps.
- Run recovery, the worker queue and the MCP rate limit assume one backend instance.
- Free-tier providers limit tokens per minute, so agent runs may wait or fail.

## Before real client data

- Everything listed in ADR 0003 to ADR 0005.
- A paid model tier with agreed data terms, and a check of which text each provider may receive.
- Agent quality measured on benchmark tasks (training and evaluation design, section 6).
