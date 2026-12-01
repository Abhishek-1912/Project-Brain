# ADR 0008: Testing, Defects and Releases

Status: Accepted for dummy data only
Date: 2026-12-01
Builds on: ADR 0001 to ADR 0007, `docs/superpowers/specs/2026-11-30-phase-8-qa-delivery-design.md`
Updates: ADR 0006 and ADR 0007 (work that needs testing is tested before job-role review)

## Context

Up to Phase 7 a coding agent opened a pull request, a person with the task's job role approved it, and the task became Done at merge. Nobody was asked to test the work, a bug found later had nowhere to live, and there was no record of what was delivered.

## Decision

**Testing comes before review**

- A new status, In testing, sits between In progress and In review. Defects always need testing. Other tasks need it when their setting is On, or when it is Project default, the contract asks for a pull request, and the project requires testing for code (the default).
- Testing is before review because the QA agent adds commits to the pull request. Tested afterwards, those commits would make the reviewed commit stale and force a second review.
- Each submission that needs testing opens a round with test cases. A round's commit can move until sign-off and is then frozen. Approval of code is refused unless it is the commit that passed.

**People sign testing off**

- Only holders of the QA job role on the project sign off, with the same Owner fallback and self-approval setting as review. The person who submitted the work counts as "self"; starting the QA agent does not.
- A failed round sends the task back with the failed cases as feedback, to the next developer run and to the pull request. An agent never signs off.

**The QA agent in a worker**

- A QA run is an ordinary agent run marked `QA`. It never changes the task's status or the pull request's draft state.
- With an open pull request it works on the same branch and may change test files only: files under `test`, `tests` or `__tests__`, or named `*.test.*`, `*.spec.*`, `*Test.java`, `*Tests.java` or `*IT.java`. The worker refuses other writes, and Spring compares the commits afterwards and fails both the run and the round if anything else changed.
- Without a pull request it writes test cases as text.

**Defects are tasks**

- A defect is a task of type `DEFECT` with a severity, steps to reproduce, expected and actual result, and optionally the Done task it was found in. Agents, contracts, pull requests, testing, review and Jira import work on defects unchanged. Jira Bug tickets import as defects.

**Releases**

- Owner and Admin group Done tasks and defects into a draft release. Notes are drafted without a model, and a person may ask for one AI rewrite, within the budget.
- Only the Owner signs off. Sign-off is refused when an item is not Done, needed testing and did not pass it, or was merged at another commit than the tested one. Open critical or high defects need a confirmation.
- A signed-off release is locked: it cannot change, and its tasks cannot be reopened, moved or deleted.
- With a linked repository, sign-off tags the default branch's commit, stored first so a retry uses the same one, and creates a GitHub release. A GitHub failure is shown with Retry and never undoes the sign-off. Project Brain never moves or deletes a tag.

## Consequences

- QA test commits are on the developer's branch and are part of the pull request.
- A pushed product change by the QA agent cannot be undone by Spring. The round fails and a developer removes or keeps it.
- The test-file rule is by path, so a test helper outside those paths is refused, and product code placed under a test folder is allowed.
- Code tasks finished before Phase 8 have no testing round, so they block a release sign-off until their testing is set to Off, which is audited.
- A task that never had a round can still be approved, even if testing was switched on while it was in review.
- Two release names that clean to the same tag cannot both be tagged on different commits.

## Before real client data

- Everything listed in ADR 0003 to ADR 0007.
- Branch protection, so QA commits and approvals are enforced on GitHub as well.
