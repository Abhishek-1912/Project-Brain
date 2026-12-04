# Project Status

Branch: main
Phase 1: Complete
Phase 1.5: Complete and merged into `main` through PR #2
Phase 2: Working model complete for dummy data only, and merged into `main` through PR #4
Phase 3: Working model complete for dummy data only, and merged into `main` through PR #6
Phase 4: Working model complete for dummy data only, and merged into `main` through PR #8. The browser check has not been done yet.
Phase 5: Working model complete for dummy data only, and merged into `main` through PR #10. The browser and Claude Code checks have not been done yet.
Phase 6: Working model complete for dummy data only, and merged into `main` through PR #12. The browser test was started, then paused by the developer, to be run fresh for the whole app after all phases are built. No browser step is recorded as passed.
Phase 7: Working model complete for dummy data only, and merged into `main` through PR #13. A fresh review of the whole branch found one Critical and five Important issues, all fixed with tests; seven minor findings are deferred. `V9` is applied to Supabase. The one real end-to-end coding run and the browser check have not been done.
Phase 8: Working model complete for dummy data only, and merged into `main` through PR #14. A fresh review of the whole branch found no Critical and five Important issues, all fixed with tests; five minor findings are deferred. `V10` is applied to Supabase. A QA agent run with a real model, a release published to real GitHub and the browser check have not been done.
Phase 9 part A (CRM and client portal): Working model complete for dummy data only, and merged into `main` through PR #16. `V11` is applied to Supabase. The browser check has not been done. Parts B and C were built after this and are merged.
Phase 9 part B (proposals, contracts and billing): Working model complete for dummy data only, and merged into `main` through PR #19. Quotations, proposals, contracts with payment milestones, numbered invoices, manual payments and the client portal views are built. Online payment is behind a gateway switch that is off (`PAYMENTS_GATEWAY=none`), because there are no Razorpay keys yet; the payment endpoints exist, the Razorpay code does not. Applying `V12`, the browser check and part C (profitability and reporting) have not been done.
Phase 9 part C (project profitability and reporting): Working model complete for dummy data only, and merged into `main` through PR #21. Cost entries, estimates, the exchange rate and the Reports page (projects ranked by margin, a project detail, and the last 12 months) are built. `V13` is applied to Supabase. The browser check has not been done.
Phase 10 (SaaS plans, limits and platform console): Working model complete for dummy data only, and merged into `main` through PR #23 on 2026-12-02. Plans and subscriptions as data, a 14-day trial for new organizations, limits for members, projects, integrations, agent runs, coding runs, storage and the AI budget, a read-only rule for ended trials and suspended or cancelled organizations, an operator-only platform console, the plan banner and Plan page, and a private deployment guide. Subscription payments are not built.
Finished: Phase 1 Tasks 0 through 14, Phase 1.5 Tasks 1 through 12, Phase 2 Tasks 1 through 10, Phase 3 Tasks 1 through 8, Phase 4 Tasks 1 through 9, Phase 5 Tasks 1 through 7, Phase 6 Tasks 1 through 14, Phase 7 Tasks 1 through 15, Phase 8 Tasks 1 through 13, Phase 9 part A Tasks 1 through 11, Phase 9 part B Tasks 1 through 12, Phase 9 part C Tasks 1 through 8
Current task: Apply `V14` to Supabase, then run the whole-app browser test (`docs/testing/browser-acceptance.md`, which includes Part 13 for Phase 10). The one real end-to-end Phase 7 coding run (GitHub App, test repo, local worker) and the full-app browser test are deferred by the developer.
Blockers: none
Phase 1 acceptance: On 2026-11-23, 135 backend tests, 83 frontend tests and the production build passed. The developer confirmed the browser flow against Supabase and the running backend.
Phase 1.5 acceptance: On 2026-11-23, 236 backend tests, 134 frontend tests, the production build and lint passed. A fresh review found no Critical issues, and its Important findings were fixed. The developer confirmed the two-user browser flow against Supabase and the running backend.
Phase 2 acceptance: On 2026-11-23, the developer confirmed the browser flow with the dummy PRD, Gemini free tier, Supabase and the running services. A fresh review then found no Critical issues, and its six Important findings were fixed. After those fixes, 63 AI service tests, 341 backend tests, 156 frontend tests, the production build and lint passed. The fixes were not repeated in the live browser flow.
Phase 3 acceptance: On 2026-11-24, the developer confirmed the architecture browser flow (generate, edit, reject, regenerate, approve, Markdown download, audit) with Supabase, using Groq's `openai/gpt-oss-120b`. A fresh review then found no Critical issues, and its Important findings were fixed. After those fixes, 92 AI service tests, 399 backend tests, 171 frontend tests, the production build and lint passed. The fixes were not repeated in the live browser flow.
Phase 4 acceptance: On 2026-11-26, 107 AI service tests, 458 backend tests, 191 frontend tests, the production build and lint passed. The developer enabled pgvector on Supabase, `V6` was applied, and the real embedding route returned 384-dimension vectors. The browser check, Part 5 of `docs/testing/browser-acceptance.md`, has not been done yet. A fresh review then found two Critical and three Important issues. Both Critical issues and two Important ones were fixed, and the HNSW recall issue is deferred as a known gap. After the fixes, 107 AI service tests, 463 backend tests and 191 frontend tests passed.
Phase 5 acceptance: On 2026-11-26, 107 AI service tests, 498 backend tests, 197 frontend tests, the production build and lint passed. `V7` was applied to Supabase, and `/mcp` refuses requests without a personal access token. The browser and Claude Code checks, Part 6 of `docs/testing/browser-acceptance.md`, have not been done yet. A fresh review then found one Critical and one Important issue, both fixed with tests: tasks created through MCP are now audited, and a removed member's tokens stay dead after they rejoin. After the fixes, 107 AI service tests, 499 backend tests and 197 frontend tests passed.
Phase 6 acceptance: On 2026-11-29, 202 AI service tests, 604 backend tests, 241 frontend tests, the production build and lint passed. The tests use fake model replies. One-off checks showed the real Python agent client works against the real `/mcp`, and the real backend client against the real AI service without provider keys. No agent has run with a real model. The browser check, Part 7 of `docs/testing/browser-acceptance.md`, has not been done yet.
Phase 6 review: On 2026-11-30 a fresh review of the whole branch found no Critical issues and one Important issue (an agent whose model had been removed from the list could run with no cost limit), fixed with a test. Eight minor findings are deferred. Download as ZIP for draft files was added afterwards. On the same day, before the merge, 202 AI service tests, 605 backend tests, 272 frontend tests, the production build and lint passed.
Phase 7 acceptance: On 2026-11-30, after the review fixes, 209 AI service tests, 51 worker tests, 723 backend tests, 292 frontend tests, the production build and lint passed. Tests use a fake GitHub, a fake Jira and fake model replies. The real Docker runner was checked once with the worker limits, and the worker image builds and runs read-only as a non-root user (1.46 GB on disk, about 57 MB of memory at idle). No coding agent has run against a real GitHub repository or a real model yet. The browser check, Part 8 of `docs/testing/browser-acceptance.md`, has not been done.
Phase 8 acceptance: On 2026-12-01, after the review fixes, 219 AI service tests, 76 worker tests, 860 backend tests, 324 frontend tests, the production build and lint passed. Tests use a fake GitHub, a fake Jira and fake model replies. The AI service tests ran on the main checkout's Python environment with packages borrowed from the worker's. The browser check, Part 9 of `docs/testing/browser-acceptance.md`, has not been done.
Go-live fixes (2026-12-02): browser requests that use `PUT` now pass CORS, `/actuator/health` is public, the Gemini models carry paid prices (the dollar budget now works for them), the upload banner and tick box ask for permission instead of "dummy data only", and the backend and AI service have Dockerfiles. The Dockerfiles have not been built. See `docs/deployment/go-live.md`.
Phase 9 part A acceptance: On 2026-12-01, after the review fixes, 923 backend tests, 349 frontend tests, the production build and lint passed. Tests use dummy data only. A fresh review of the whole branch found no Critical and one Important issue (a team member could become a client user of their own organization and decide for the client), fixed with tests, and one minor finding raised and fixed (the portal's change-request box carried over to a newer scope version); three minor findings are deferred. The browser check, Part 10 of `docs/testing/browser-acceptance.md`, has not been done.
Phase 9 part B acceptance: On 2026-12-02, 996 backend tests, 370 frontend tests, the production build and lint passed. Tests use dummy data only and never call Razorpay; online payment is tested through a fake gateway that exists only in test code. A fresh review of the whole branch found one Critical issue (voiding the same payment twice at once removed it twice from the amount paid) and four Important ones (a cancelled invoice still showed money owed; a payment after a cancel was invisible; oversized amounts gave a server error; tax percent allowed 3 decimals), all fixed with tests; nine minor findings are deferred. The browser check, Part 11 of `docs/testing/browser-acceptance.md`, has not been done.
Phase 9 part C acceptance: On 2026-12-02, 1049 backend tests, 391 frontend tests, the production build and lint passed. Tests use dummy data only. A fresh review of the whole branch found no Critical and two Important issues (a project in more than one currency still showed the most used currency's revenue; the Months result subtracted the costs of projects whose revenue was left out), both fixed with tests; eleven minor findings are deferred. The browser check, Part 12 of `docs/testing/browser-acceptance.md`, has not been done.
Phase 10 acceptance: On 2026-12-02, 1106 backend tests, 412 frontend tests, the production build and lint passed. Tests use dummy data only. A fresh review of the whole branch found no Critical issues and three Important ones, fixed with tests: two creations at once could make two trials, a cancelled or suspended trial freed the trial slot, and the platform subscription function accepted a trial with no end date and fractional overrides. Accepting an invite into a read-only organization is now refused. The race on the last coding-run slot is left as a known gap.
AI provider: `AI_PROVIDER` chooses `groq` or `gemini` (default). Local development currently uses Groq's free tier.
Database: Migrations `V1` to `V13` are applied to Supabase (pgvector 0.8.2 too). On 2026-12-02 the developer started the backend from the up-to-date main folder against the Supabase project, and `brain.flyway_schema_history` then showed 13 rows (`V1` to `V13`); the first attempt that day ran from an old Phase 6 folder that only knew `V1` to `V8` and changed nothing. Do not edit any applied migration; a fix goes in a new `V14`. New migrations are applied when the backend first starts against Supabase, so try each one on a throwaway Supabase project first. `V14` (plans, subscriptions, platform tables and console functions) is written and tested but NOT applied to Supabase yet.
MCP: The backend serves MCP at `/mcp` for personal access tokens created on the Access tokens page, and for short-lived read-only agent run tokens.
Agents: A person runs a role-based agent on a task with a contract. LangGraph runs in the AI service and reads only through `/mcp`. Submissions go through the normal review. A Code change task runs in an isolated worker (local Docker or GitHub Actions) that commits to a branch of the project's linked GitHub repository and opens a pull request; a person approves it at a commit in Project Brain and merges it on GitHub, and the task becomes Done at merge.
CRM and client portal: Owners and Admins keep leads, clients, contacts, opportunities and follow-ups. Client contacts are invited with a one-time link and sign in to `/portal`, where they see only their client's linked projects. They approve frozen scope versions and accept signed-off releases there. Client users are never organization members, and portal requests never set the organization (ADR 0009).
Testing and releases: Work that needs testing goes to In testing, where the QA agent and a person with the QA job role test it before review. Bugs found after Done are Defect tasks. The Owner signs off releases of Done work, tagged on GitHub when a repository is linked.
GitHub: One Project Brain GitHub App, installed per repository, with short-lived tokens per repository. Set up with `docs/setup/github-app.md`; workers with `docs/setup/local-worker.md`.
Jira: The Owner connects Jira Cloud with an encrypted API token; tickets import as Backlog tasks and hear about the pull request and Done. Set up with `docs/setup/jira.md`.
Embeddings: The AI service uses local `BAAI/bge-small-en-v1.5` through `fastembed`. Start it with `FASTEMBED_CACHE_PATH=$HOME/.cache/fastembed`, or it downloads the model again into a temporary folder.
Decisions: `docs/decisions/0001-auth-and-tenant-isolation.md`, `docs/decisions/0002-team-and-approval-model.md`, `docs/decisions/0003-ai-service-boundary.md`, `docs/decisions/0004-knowledge-engine.md`, `docs/decisions/0005-universal-mcp.md`, `docs/decisions/0006-agent-orchestration.md`, `docs/decisions/0007-github-workers-jira.md`, `docs/decisions/0008-qa-delivery.md` and `docs/decisions/0009-crm-client-portal.md`.

## Known gaps

- SRS and blueprint pages (printable, built from stored data, no AI): the SRS covers one requirement document, the blueprint the approved architecture or the draft. No Word file; PDF comes from the browser's print. Not checked in a browser; its steps are Part 26 of `docs/testing/browser-acceptance.md`.
- Phase 10 is not checked in a browser. Its steps are Part 13 of `docs/testing/browser-acceptance.md`.
- Subscription payments are not built: no gateway, no upgrade screen, no renewal. The platform operator moves organizations between plans by hand.
- There are no emails: nobody is told that a trial is ending or a limit was reached, except by the banner and the refusal message.
- Platform operators are added with one line of SQL (see `docs/deployment/private-deployment.md`). The Owner role cannot be moved to another person.
- The console does not show the operator's saved note for an organization, and saving a change without a note clears it.
- Private deployment is a guide only; nothing is automated (ADR 0013).
- Two coding runs started at the same instant could both pass the concurrent coding run limit by one (the run is counted only once its worker ticket exists).
- Minor Phase 10 review findings deferred: a run still going when an organization is suspended may spend AI and then fail as ACCESS_REVOKED, and a QA run can stay RUNNING until the watchdog ends it; any organization context can ask whether another organization is writable (ids are random UUIDs); the app role holds UPDATE on the subscription row (only needed to lock it).
- Phase 9 part C is not checked in a browser. Its steps are Part 12 of `docs/testing/browser-acceptance.md`.
- Reports have no charts and no export, and costs that belong to no project are left out: gross margin counts direct project costs only.
- There is one exchange rate; changing it changes every past AI cost and margin. Hours on a developer entry are a calculator only, not a timer.
- A project with revenue in another currency, or in more than one currency, shows no margin until it is in rupees. A month with invoices in another currency shows no result.
- Reports with no exchange rate show entered costs only, labelled as the total, until the rate is set.
- Phase 9 part B is not checked in a browser. Its steps are Part 11 of `docs/testing/browser-acceptance.md`.
- Online payment is off until Razorpay keys exist: the Pay button says so, and the portal's checkout step is a `TODO(razorpay)` hook. The Razorpay webhook needs a public address, so it only works on a hosted environment.
- Invoices are plain: one optional tax line, no GST rules, no refunds or credit notes, no PDF files (print or Save as PDF in the browser) and no email.
- Part B shows one currency per project for revenue; part C will refine this.
- Phase 9 part A is not checked in a browser. Its steps are Part 10 of `docs/testing/browser-acceptance.md`.
- There is no email: portal invite links are copied by hand, and the team notices client decisions only on **My reviews**.
- A client contact's name on a decision is copied when they decide, so a later rename of the contact does not change it.
- Portal progress counts stories done by their task. A story with several tasks, or work outside stories, is not shown.
- The Owner cannot send scope while a person holds the Project Manager job role on the project; the Owner is only the fallback.
- Three minor Phase 9 part A review findings are deferred: two scope or release sends at the same moment can answer 500 instead of 409; the portal audit policy for `brain_migrator` does not limit the organization (no current function misuses it); and accepting an invite for an archived client succeeds but then shows no access until the client is restored.

- Phase 8 is not checked in a browser. Its steps are Part 9 of `docs/testing/browser-acceptance.md`.
- No QA agent has run against a real repository or a real model, and no release has been published to real GitHub.
- A GitHub failure while posting testing feedback on the pull request is only logged; the tester is not told.
- Code tasks finished before Phase 8 have no testing record and block a release sign-off until their testing is set to Off.
- A task that never had a testing round can be approved even if testing was switched on while it was in review.
- The QA agent's test-file rule is by path. A product change it pushes cannot be undone by Project Brain; the round fails instead.
- Two release names that clean to the same git tag cannot both be published on different commits.
- A task in a signed-off release can never be deleted.
- The My reviews testing list shows the oldest 100 sign-offs.
- Five minor Phase 8 review findings are deferred: MCP `list_tasks` cannot filter by `IN_TESTING`; a QA run's failure and its round failure are saved separately; a testing comment that GitHub refuses is not shown to the tester; the release screen does not mark items whose testing was switched Off after Done; and a deleted task leaves a draft release without any notice.
- A commit a person pushes during a QA run is checked with the run's own, so product files in it fail the round.
- Refreshing an expired token has automated tests only.
- The project screen has no restore action, although the API can set an archived project back to `ACTIVE`.
- Task updates are not audited as general edits. Task creation is audited from Phase 5. Review actions and organization, project, team, invite and task deletion changes are audited.
- Production needs custom SMTP for sign-up and password email, because Supabase's built-in email service is rate limited. For manual tests, create users in the Dashboard with Auto Confirm User.
- Supabase **Confirm email** must stay enabled wherever invites are used.
- The production JavaScript bundle is above Vite's 500 kB warning limit.
- Database policies do not independently stop arbitrary SQL as `brain_app` from changing roles inside the current organization.
- The My reviews badge can stay stale after a team change until it refetches, and can briefly show the previous organization's count.
- Editing a role and another field on an old `DONE` task without a role shows a confusing message.
- Invites created by a later-removed Admin stay valid until cancelled or expired.
- Real documents need a paid Gemini tier, spending limits, retention and deletion rules, and client consent (`docs/deployment/go-live.md`). The upload screen now asks for permission instead of "dummy data only", and documents are stored in the database. There is no screen to delete a document, project or organization.
- AI run recovery assumes one backend instance. A second instance starting up would mark the first instance's active runs as failed.
- Regenerating stories replaces all drafts, including hand-edited drafts, after a confirmation.
- Ten minor Phase 2 review findings are deferred, including differing Python and Spring story limits, older answers on dismissed repeat questions, very short verified quotes, and story-run usage not shown on screen.
- The AI service has no committed start script yet. It must be started with only its own settings: `AI_PROVIDER`, the chosen provider's key and model, and `AI_SERVICE_TOKEN`.
- Groq's free tier allows about 8,000 tokens per minute for `openai/gpt-oss-120b`, so larger architecture runs can hit rate limits or be cut off. Try again reuses finished steps.
- Eleven minor Phase 3 review findings are deferred, including unknown fields kept in edited sections, Markdown paragraphs starting with "1. " rendering as lists, and the database not tying reviews, versions, and reused steps to the same project (a fix would need a `V6` migration).
- Phase 5 has not been checked in a browser or with Claude Code. Its steps are Part 6 of `docs/testing/browser-acceptance.md`.
- MCP has personal access tokens only, so web connectors that require OAuth, such as claude.ai's, cannot connect yet.
- The MCP rate limit (60 requests a minute per token) is kept in memory and assumes one backend instance.
- MCP `list_tasks` returns at most the newest 100 tasks.
- MCP resources are templates, so clients that only list resources show none. Use the tools or the resource addresses instead.
- Eight minor Phase 5 review findings are deferred, including no Origin check or smaller request size limit on `/mcp`, the created token staying in browser memory until the page is left, and the rate limit answering with HTTP 429 instead of a tool error.
- Phase 4 has not been checked in a browser. All pending browser checks are in `docs/testing/browser-acceptance.md`.
- Knowledge relevance uses a cosine similarity of at least 0.6, not yet checked against the ten dummy questions. An unrelated sentence pair scored 0.58 with the real model, so real content may need a higher threshold.
- Knowledge indexing recovery assumes one backend instance, like AI runs.
- The knowledge HNSW vector index filters by organization and project after its approximate scan, so recall could drop at multi-tenant volume. Check before real tenants.
- Eight minor Phase 4 review findings are deferred, including lists capped at 100 sources and notes, sources not polling right after a rebuild or note save, and a rebuild racing a fresh approval.
- The embedding model is English-first.
- Knowledge search has an API but no screen of its own. Ask uses it.
- Story and clarification citations link to the project's requirements list, not to the exact item.
- Test database pools are limited to 6 connections each, because cached Spring test contexts otherwise exhaust PostgreSQL's connection limit.
- Architecture output is a design document only. It does not generate code, migrations, or diagrams, and is not checked against real code.
- Phase 6 is not checked in a browser: the test was paused. No agent run with a real model is recorded. Its steps are in Part 7 of `docs/testing/browser-acceptance.md`.
- Download as ZIP gives untested draft files. Read them before running anything.
- Agent runs, the run queue and run recovery assume one backend instance, like the MCP rate limit.
- A running agent cannot be cancelled. The 15 minute time limit ends it.
- A saved agent version is live at once. The benchmark gate and grouping rejections into proposed lessons are deferred.
- The monthly budget is checked when work starts and is not reserved, so runs started together can pass it by at most their own caps.
- Free model tiers cost $0, so only the token limits hold them. The model list was taken from third-party pages, not the providers' pricing pages.
- Groq's free tier may refuse or rate limit agent runs, which make several calls. A run waits once for a limit, then fails.
- The contract editor can keep or remove linked stories but cannot add new ones, because no screen lists all approved stories of a project.
- Tasks created before Phase 6 have no contract until someone adds or drafts one.
- Changing a task's job role during a run is allowed, and the new role then approves.
- The backend refuses submissions over 300 KB.
- Phase 7 has not run against real GitHub, a real model or real Jira; only fakes. Its browser steps are Part 8 of `docs/testing/browser-acceptance.md`.
- A GitHub installation token with contents write can push to any branch of its one repository. Each worker gets its own token, revoked when its run ends. The worker pushes only its own branch, restores git's settings and removes hooks before every git call, and stops every process a command leaves behind; branch protection on the default branch (requiring `project-brain/approval`) is the backstop.
- A GitHub App installation belongs to the first organization that links it. An organization could still claim another one's installation by entering its number first; proper proof of ownership (signing in with GitHub) is planned for Phase 10, agreed with the developer on 2026-11-30.
- Local Docker does not cap a worker's disk space. Memory, CPU and processes are capped.
- The allowlist proxy for local workers is described in `docs/setup/local-worker.md` but not shipped as a ready container.
- The GitHub Actions runner needs a backend address GitHub can reach, so on a laptop it works only through a tunnel. It is tested with a fake GitHub only.
- The worker's MCP project lookups (`SyncToolbox`) have no automated test; the coder still works with files alone if they fail.
- The watchdog, the merge watcher and worker slots assume one backend instance, like the other background jobs. Only one coding run runs at a time by default.
- A merge or close is noticed within about two minutes, because GitHub cannot call a laptop. Audit records of those changes name the person who started the task's newest agent run, marked as coming from GitHub.
- "Draft" and "Ready for review" on the pull request card are worked out from the task, because GitHub's draft flag is not stored.
- Jira updates run when the event happens, with a 15 second limit per call, so a slow Jira can delay the merge watcher or a run's start.
- Free models are weak at coding; realistic tasks are small. No paid model is on the model list.
- There is no Create repo button and no Claude Code coder yet.
- The worker image is 1.46 GB on disk, above the 900 MB the plan aimed for.
- Seven minor Phase 7 review findings are deferred: a pull request is marked ready before the submission is saved, so a failed save leaves it ready; parallel model calls could each pass the cap check (the worker calls one at a time); the Approve button does not show or wait for the commit it approves; Stop answers "only a running coding agent" during the seconds a run is starting; the two-minute ticket may be short for a cold GitHub Actions start; a GitHub outage during Run reads as "cannot reach the linked repository"; and the disk limit is not enforced.
- Analysis, stories, architecture and Ask use the model set on the AI service. One that is not on the backend's model list is recorded as costing $0.
- Eight minor Phase 6 review findings are deferred: a manual status change can slip in while a run starts; startup recovery could fail a run started in the first moment after boot; tokens of a model call cut off by the time limit are not recorded; one reply can pass the token cap slightly; the backend prices a run from the model the AI service reports; a refused tool name chosen by a model can show on Agent activity; the Run dialog shows the agent's limits even when the monthly budget leaves less; and the free model prices were not checked on the providers' pricing pages.

## Development notes

- The AI service needs its packages installed again for Phase 6 (`pip install -e .` in `ai-service`) because `langgraph` and `mcp` are new.
- `AGENT_MCP_URL` tells the AI service where the backend's `/mcp` is (default `http://localhost:8080/mcp`). `AGENT_MAX_OUTPUT_TOKENS` on the AI service sets the room for one agent reply (default 4096).
- An agent run needs the provider key for the model its setup names, so set the key for every provider you choose.

- The Supabase bootstrap is done, and the Phase 1 Postman collection passed against the running backend.
- Database tests need Docker Desktop running. If `docker` is not on `PATH`, use `~/.docker/bin` with `DOCKER_HOST=unix://$HOME/.docker/run/docker.sock` and `TESTCONTAINERS_DOCKER_SOCKET_OVERRIDE=/var/run/docker.sock`.

## Rulings

- Organization PATCH changes `name` only, so the slug stays stable.
- `size` above 100 is capped at 100 rather than rejected.
- `Organization` includes the caller's `role`, so the UI can show the right controls without another request.
- Commits are made by the developer after review.
- Generated Spring test boilerplate was removed, because `PostgresTestBase` replaces it and the default context test would need a real database.
- Real `.env` values load only with the `local` Spring profile, so tests cannot reach Supabase.
