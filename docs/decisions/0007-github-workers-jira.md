# ADR 0007: GitHub, Coding Workers and Jira

Status: Accepted for dummy data only
Date: 2026-11-30
Builds on: ADR 0001 to ADR 0006, `docs/superpowers/specs/2026-11-30-phase-7-github-coding-agents-design.md`
Updates: ADR 0006 (a coding agent may now change files, only on its own branch, in an isolated worker)

## Context

Phase 7 makes agents deliver real code: on a branch of the client's private GitHub repository, as a pull request a person reviews and merges. The work runs in a container that executes project code, so it must hold as little power as possible, and the developer wants to watch each step live. Some clients track work in Jira.

## Decision

**GitHub through one app, one repository at a time**

- Project Brain uses its own GitHub App. Whoever owns a repository installs it on that repository only, and links it to one project.
- Spring signs short JWTs with the app key (from the environment, never committed) and asks GitHub for installation tokens limited to one repository id and the permissions each use needs. Tokens last at most an hour and are cached until five minutes before they expire.
- Spring itself creates the branch, the first empty commit and the draft pull request, sets drafts and ready-for-review, posts rejection comments, and sets the `project-brain/approval` commit status.

**A self-contained worker per run**

- Each coding run starts one worker through the `WorkerRunner` interface. Phase 7 has local Docker and GitHub Actions; a cloud server or managed sandbox can follow behind the same interface.
- Local Docker limits each worker to 2 CPUs, 2 GB of memory with no extra swap, and 512 processes, with a read-only file system apart from `/work` and `/tmp`, no host folders, no Docker socket, no added capabilities, a non-root user, and a network that reaches only an allowlist proxy.
- A worker starts with only a one-time ticket (stored hashed, usable once, for two minutes, while the run is queued). It exchanges the ticket for the run's token and a GitHub token with contents write on that one repository. It never holds model keys, the GitHub App key, the developer's keys or the Jira token.
- The worker writes only inside the repository, never `.git` or `.github/workflows`, runs only the repository's own build, test and lint commands, and pushes only the run branch.
- Every model call goes through Spring, which refuses a call that could pass the run's token cap or a used-up budget, records the tokens before replying, and relays it to the AI service, which holds the provider keys.
- The worker reports each step with a summary written from facts and a heartbeat. A watchdog ends runs that go silent for two minutes, pass twenty minutes, or never claim their ticket, and stops the worker. Startup recovery stops workers of abandoned runs.

**People approve and merge**

- An agent never approves or merges. A person with the task's job role approves in Project Brain, at the exact commit they reviewed; if the pull request has moved on, approval is refused.
- An approved task waits as `APPROVED`. A person merges on GitHub. A merge watcher polls open pull requests every two minutes (GitHub cannot call a laptop): a merge makes the task Done, a close without merge sends it back to work, and new commits after approval send it back to review.
- Branch protection on the default branch, requiring `project-brain/approval`, makes GitHub itself refuse an unapproved merge. Project Brain records an unapproved merge as such when protection is off.

**Jira through one stored token**

- The Owner connects Jira Cloud with an account email and API token. The token is encrypted with AES-256-GCM, bound to the organization, with a key from the environment, and can be read only through a database function scoped to the current organization. Only Spring uses it.
- Tickets are imported as Backlog tasks. Jira hears about the pull request and the Done. Jira failures are recorded on the task with a retry, and never block Project Brain.

## Consequences

- A GitHub installation token with contents write can push to any branch of its one repository. The worker pushes only its branch by construction, and branch protection is what stops a push to the default branch.
- Prompt injection in repository files, command output or tickets can influence the code an agent writes, but cannot change workflows, reach other branches, approve, merge, or spend past the caps. A reviewer still reads the code.
- Local Docker cannot reliably cap disk space on every setup.
- The GitHub Actions runner needs a backend address GitHub can reach, so on a laptop it works only through a tunnel.
- The watchdog, the merge watcher and worker slots assume one backend instance.

## Before real client data

- Everything listed in ADR 0003 to ADR 0006.
- Branch protection on every linked repository, and a review of who can install the GitHub App.
- A hosted backend address for workers, and the GitHub App and Jira keys held in a secrets manager.
